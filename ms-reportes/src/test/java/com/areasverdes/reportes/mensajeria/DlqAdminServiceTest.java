package com.areasverdes.reportes.mensajeria;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Envelope;
import com.rabbitmq.client.GetResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.ChannelCallback;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DlqAdminServiceTest {

    private static final String DLQ = "areas.mantenimiento.dlq";
    private static final String EXCHANGE = "areas.mantenimiento.exchange";
    private static final String COLA_ORIGEN = "reportes.mantenimiento.queue";

    @Mock
    private RabbitTemplate rabbitTemplate;
    @Mock
    private AmqpAdmin rabbitAdmin;
    @Mock
    private Channel channel;

    private DlqAdminService service;

    @BeforeEach
    void setUp() {
        service = new DlqAdminService(rabbitTemplate, rabbitAdmin, new ObjectMapper(), new DlqLock());
    }

    /** Hace que rabbitTemplate.execute(callback) ejecute el callback con el canal simulado. */
    private void ejecutarCallbacksConCanalSimulado() {
        when(rabbitTemplate.execute(any())).thenAnswer(inv -> {
            ChannelCallback<?> callback = inv.getArgument(0);
            return callback.doInRabbit(channel);
        });
    }

    /** Mensaje como lo deja RabbitMQ en la DLQ: x-death con el exchange y la routing key originales. */
    private static GetResponse mensajeMuerto(long tag, String routingKeyOriginal, String json) {
        Map<String, Object> xDeath = new HashMap<>();
        xDeath.put("queue", "reportes.mantenimiento.queue");
        xDeath.put("reason", "rejected");
        xDeath.put("count", 1L);
        xDeath.put("time", new Date(0));
        xDeath.put("exchange", EXCHANGE);
        xDeath.put("routing-keys", List.of(routingKeyOriginal));

        Map<String, Object> headers = new HashMap<>();
        headers.put("x-death", List.of(xDeath));
        headers.put("x-first-death-queue", "reportes.mantenimiento.queue");
        headers.put("__TypeId__", "com.areasverdes.areas.event.MantenimientoEvent");

        AMQP.BasicProperties props = new AMQP.BasicProperties.Builder()
                .contentType("application/json")
                .messageId("msg-" + tag)
                .headers(headers)
                .build();
        // La routing key del envelope es la de dead-letter: NO debe usarse al reprocesar.
        Envelope envelope = new Envelope(tag, false, "areas.mantenimiento.dlx", "mantenimiento.dead");
        return new GetResponse(envelope, props, json.getBytes(StandardCharsets.UTF_8), 0);
    }

    @Test
    void contarDevuelveLaCantidadDeMensajesDeLaDlq() {
        when(rabbitAdmin.getQueueInfo(DLQ)).thenReturn(new QueueInformation(DLQ, 7, 0));

        assertThat(service.contar()).isEqualTo(7);
    }

    @Test
    void contarDevuelveCeroSiLaDlqNoExiste() {
        when(rabbitAdmin.getQueueInfo(DLQ)).thenReturn(null);

        assertThat(service.contar()).isZero();
    }

    @Test
    void listarLeeSinConsumirYDevuelveCadaMensajeConNackRequeue() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(channel.basicGet(DLQ, false)).thenReturn(
                mensajeMuerto(1, "mantenimiento.programado", "{\"mantenimientoId\":9,\"estado\":\"PROGRAMADO\"}"),
                mensajeMuerto(2, "mantenimiento.completado", "no-es-json"),
                null);

        List<MensajeDlq> mensajes = service.listar(20);

        assertThat(mensajes).hasSize(2);
        MensajeDlq primero = mensajes.get(0);
        assertThat(primero.contentType()).isEqualTo("application/json");
        assertThat(primero.body()).isInstanceOf(JsonNode.class);
        assertThat(((JsonNode) primero.body()).get("mantenimientoId").asLong()).isEqualTo(9);
        assertThat(primero.exchangeOriginal()).isEqualTo(EXCHANGE);
        assertThat(primero.routingKeyOriginal()).isEqualTo("mantenimiento.programado");
        RegistroMuerte muerte = primero.xDeath().get(0);
        assertThat(muerte.queue()).isEqualTo("reportes.mantenimiento.queue");
        assertThat(muerte.reason()).isEqualTo("rejected");
        assertThat(muerte.count()).isEqualTo(1);
        assertThat(muerte.time()).isNotNull();
        assertThat(mensajes.get(1).body()).isEqualTo("no-es-json");

        // Nada se consume: cada mensaje vuelve a la DLQ con requeue=true y nunca hay ack.
        verify(channel).basicNack(1L, false, true);
        verify(channel).basicNack(2L, false, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    void listarRespetaElLimite() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(1, "mantenimiento.programado", "{}"));

        assertThat(service.listar(1)).hasSize(1);
        verify(channel, times(1)).basicGet(DLQ, false);
    }

    @Test
    void reprocesarRepublicaSoloEnLaColaDondeMurioViaExchangePorDefectoYHaceAckDespues() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(rabbitAdmin.getQueueInfo(COLA_ORIGEN)).thenReturn(new QueueInformation(COLA_ORIGEN, 0, 1));
        String body = "{\"mantenimientoId\":9,\"estado\":\"COMPLETADO\"}";
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(5, "mantenimiento.completado", body), null);

        ResultadoReproceso resultado = service.reprocesar(10);

        assertThat(resultado.reprocesados()).isEqualTo(1);
        assertThat(resultado.omitidos()).isZero();

        ArgumentCaptor<AMQP.BasicProperties> props = ArgumentCaptor.forClass(AMQP.BasicProperties.class);
        ArgumentCaptor<byte[]> cuerpo = ArgumentCaptor.forClass(byte[].class);
        InOrder orden = inOrder(channel);
        orden.verify(channel).confirmSelect();
        // Exchange por defecto ("") + routing key = cola de x-death: vuelve SOLO a esa cola.
        orden.verify(channel).basicPublish(eq(""), eq(COLA_ORIGEN), props.capture(), cuerpo.capture());
        orden.verify(channel).waitForConfirmsOrDie(anyLong());
        orden.verify(channel).basicAck(5L, false);

        assertThat(new String(cuerpo.getValue(), StandardCharsets.UTF_8)).isEqualTo(body);
        assertThat(props.getValue().getContentType()).isEqualTo("application/json");
        assertThat(props.getValue().getHeaders())
                .doesNotContainKeys("x-death", "x-first-death-queue")
                .containsEntry("__TypeId__", "com.areasverdes.areas.event.MantenimientoEvent")
                .containsEntry(DlqAdminService.HEADER_REPROCESOS, 1L);
        // Ni el exchange de mantenimientos (duplicaría la notificación) ni la routing key de dead-letter.
        verify(channel, never()).basicPublish(eq(EXCHANGE), anyString(), any(), any());
        verify(channel, never()).basicPublish(anyString(), eq("mantenimiento.completado"), any(), any());
        verify(channel, never()).basicPublish(anyString(), eq("mantenimiento.dead"), any(), any());
    }

    @Test
    void siLaColaDestinoNoExisteNoPublicaYDejaElMensajeEnLaDlq() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(rabbitAdmin.getQueueInfo(COLA_ORIGEN)).thenReturn(null);
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(6, "mantenimiento.programado", "{}"), (GetResponse) null);

        ResultadoReproceso resultado = service.reprocesar(10);

        assertThat(resultado).isEqualTo(new ResultadoReproceso(0, 1));
        verify(channel, never()).basicPublish(anyString(), anyString(), any(), any());
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
        verify(channel).basicNack(6L, false, true);
    }

    @Test
    void siLaPublicacionFallaNoHaceAckYDevuelveElMensajeALaDlq() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(rabbitAdmin.getQueueInfo(COLA_ORIGEN)).thenReturn(new QueueInformation(COLA_ORIGEN, 0, 1));
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(5, "mantenimiento.programado", "{}"));
        doThrow(new java.io.IOException("canal cerrado")).when(channel)
                .basicPublish(anyString(), anyString(), any(), any());

        ResultadoReproceso resultado = service.reprocesar(10);

        assertThat(resultado.reprocesados()).isZero();
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
        verify(channel).basicNack(5L, false, true);
    }

    @Test
    void mensajeSinXDeathNoSeRepublicaYQuedaEnLaDlq() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        AMQP.BasicProperties props = new AMQP.BasicProperties.Builder().contentType("text/plain").build();
        GetResponse sinXDeath = new GetResponse(new Envelope(3, false, "", DLQ), props, "hola".getBytes(), 0);
        when(channel.basicGet(DLQ, false)).thenReturn(sinXDeath, (GetResponse) null);

        ResultadoReproceso resultado = service.reprocesar(10);

        assertThat(resultado).isEqualTo(new ResultadoReproceso(0, 1));
        verify(channel, never()).basicPublish(anyString(), anyString(), any(), any());
        verify(channel).basicNack(3L, false, true);
    }

    @Test
    void purgarVaciaLaDlqYDevuelveCuantosElimino() {
        when(rabbitAdmin.purgeQueue(DLQ)).thenReturn(4);

        assertThat(service.purgar()).isEqualTo(4);
        verify(rabbitAdmin).purgeQueue(DLQ);
    }
}
