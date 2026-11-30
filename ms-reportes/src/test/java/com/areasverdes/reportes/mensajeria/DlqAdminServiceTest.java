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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Una DLQ por cola de trabajo: las operaciones abarcan todas o la que indique el parámetro {@code cola}. */
@ExtendWith(MockitoExtension.class)
class DlqAdminServiceTest {

    private static final String DLQ = "reportes.mantenimiento.queue.dlq";
    private static final String COLA_ORIGEN = "reportes.mantenimiento.queue";
    private static final String DLQ_NOTIF = "notificaciones.completado.queue.dlq";
    private static final String COLA_NOTIF = "notificaciones.completado.queue";
    private static final String EXCHANGE = "areas.mantenimiento.exchange";
    private static final String DLX = "areas.mantenimiento.dlx";

    @Mock
    private RabbitTemplate rabbitTemplate;
    @Mock
    private AmqpAdmin rabbitAdmin;
    @Mock
    private Channel channel;

    private DlqAdminService service;

    @BeforeEach
    void setUp() {
        service = new DlqAdminService(rabbitTemplate, rabbitAdmin, new ObjectMapper(), new DlqLock(),
                new DlqProperties(List.of(DLQ, DLQ_NOTIF)));
    }

    /** Hace que rabbitTemplate.execute(callback) ejecute el callback con el canal simulado. */
    private void ejecutarCallbacksConCanalSimulado() {
        when(rabbitTemplate.execute(any())).thenAnswer(inv -> {
            ChannelCallback<?> callback = inv.getArgument(0);
            return callback.doInRabbit(channel);
        });
    }

    /** Mensaje como lo deja RabbitMQ en su DLQ: x-death con la cola de origen y el exchange/routing key originales. */
    private static GetResponse mensajeMuerto(long tag, String colaOrigen, String routingKeyOriginal, String json) {
        Map<String, Object> xDeath = new HashMap<>();
        xDeath.put("queue", colaOrigen);
        xDeath.put("reason", "rejected");
        xDeath.put("count", 1L);
        xDeath.put("time", new Date(0));
        xDeath.put("exchange", EXCHANGE);
        xDeath.put("routing-keys", List.of(routingKeyOriginal));

        Map<String, Object> headers = new HashMap<>();
        headers.put("x-death", List.of(xDeath));
        headers.put("x-first-death-queue", colaOrigen);
        headers.put("__TypeId__", "com.areasverdes.areas.event.MantenimientoEvent");

        AMQP.BasicProperties props = new AMQP.BasicProperties.Builder()
                .contentType("application/json")
                .messageId("msg-" + tag)
                .headers(headers)
                .build();
        // La routing key del envelope es la de dead-letter (el nombre de la DLQ): NO debe usarse al reprocesar.
        Envelope envelope = new Envelope(tag, false, DLX, colaOrigen + ".dlq");
        return new GetResponse(envelope, props, json.getBytes(StandardCharsets.UTF_8), 0);
    }

    private static GetResponse mensajeMuerto(long tag, String routingKeyOriginal, String json) {
        return mensajeMuerto(tag, COLA_ORIGEN, routingKeyOriginal, json);
    }

    // ---------------------------------------------------------------- resolver / contar

    @Test
    void sinParametroAbarcaTodasLasDlq() {
        assertThat(service.colas()).containsExactly(DLQ, DLQ_NOTIF);
        assertThat(service.resolver(null)).containsExactly(DLQ, DLQ_NOTIF);
        assertThat(service.resolver("  ")).containsExactly(DLQ, DLQ_NOTIF);
    }

    @Test
    void laColaSePuedeIndicarPorElNombreDeLaDlqOPorElDeSuColaDeOrigen() {
        assertThat(service.resolver(DLQ_NOTIF)).containsExactly(DLQ_NOTIF);
        assertThat(service.resolver(COLA_NOTIF)).containsExactly(DLQ_NOTIF);
    }

    @Test
    void unaColaDesconocidaSeRechazaListandoLasValidas() {
        assertThatThrownBy(() -> service.resolver("otra.queue"))
                .isInstanceOf(DlqNoEncontradaException.class)
                .hasMessageContaining("otra.queue")
                .hasMessageContaining(DLQ)
                .hasMessageContaining(DLQ_NOTIF);
        assertThatThrownBy(() -> service.contar("areas.mantenimiento.dlq")).isInstanceOf(DlqNoEncontradaException.class);
        verifyNoInteractions(rabbitAdmin, rabbitTemplate);
    }

    @Test
    void contarSumaLasMensajesDeTodasLasDlqYDetallaCadaUna() {
        when(rabbitAdmin.getQueueInfo(DLQ)).thenReturn(new QueueInformation(DLQ, 7, 0));
        when(rabbitAdmin.getQueueInfo(DLQ_NOTIF)).thenReturn(new QueueInformation(DLQ_NOTIF, 3, 0));

        assertThat(service.contar()).isEqualTo(10);
        assertThat(service.contarPorDlq(null)).containsExactly(Map.entry(DLQ, 7L), Map.entry(DLQ_NOTIF, 3L));
    }

    @Test
    void contarConColaConsultaSoloEsaDlq() {
        when(rabbitAdmin.getQueueInfo(DLQ_NOTIF)).thenReturn(new QueueInformation(DLQ_NOTIF, 3, 0));

        assertThat(service.contar(COLA_NOTIF)).isEqualTo(3);
        verify(rabbitAdmin, never()).getQueueInfo(DLQ);
    }

    @Test
    void contarDevuelveCeroSiLasDlqNoExisten() {
        when(rabbitAdmin.getQueueInfo(anyString())).thenReturn(null);

        assertThat(service.contar()).isZero();
    }

    // ---------------------------------------------------------------- listar

    @Test
    void listarLeeSinConsumirYDevuelveCadaMensajeConNackRequeue() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(channel.basicGet(DLQ, false)).thenReturn(
                mensajeMuerto(1, "mantenimiento.programado", "{\"mantenimientoId\":9,\"estado\":\"PROGRAMADO\"}"),
                mensajeMuerto(2, "mantenimiento.completado", "no-es-json"),
                null);

        List<MensajeDlq> mensajes = service.listar(20, DLQ);

        assertThat(mensajes).hasSize(2);
        MensajeDlq primero = mensajes.get(0);
        assertThat(primero.contentType()).isEqualTo("application/json");
        assertThat(primero.body()).isInstanceOf(JsonNode.class);
        assertThat(((JsonNode) primero.body()).get("mantenimientoId").asLong()).isEqualTo(9);
        assertThat(primero.exchangeOriginal()).isEqualTo(EXCHANGE);
        assertThat(primero.routingKeyOriginal()).isEqualTo("mantenimiento.programado");
        RegistroMuerte muerte = primero.xDeath().get(0);
        assertThat(muerte.queue()).isEqualTo(COLA_ORIGEN);
        assertThat(muerte.reason()).isEqualTo("rejected");
        assertThat(muerte.count()).isEqualTo(1);
        assertThat(muerte.time()).isNotNull();
        assertThat(mensajes.get(1).body()).isEqualTo("no-es-json");

        // Nada se consume: cada mensaje vuelve a la DLQ con requeue=true y nunca hay ack.
        verify(channel).basicNack(1L, false, true);
        verify(channel).basicNack(2L, false, true);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
        verify(channel, never()).basicGet(eq(DLQ_NOTIF), anyBoolean());
    }

    @Test
    void listarRespetaElLimiteTotalEntreTodasLasDlq() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(1, "mantenimiento.programado", "{}"));

        assertThat(service.listar(1)).hasSize(1);
        verify(channel, times(1)).basicGet(DLQ, false);
        // El límite ya se cumplió con la primera DLQ: ni siquiera se mira la segunda.
        verify(channel, never()).basicGet(eq(DLQ_NOTIF), anyBoolean());
    }

    @Test
    void listarSinColaRecorreTodasLasDlqYCompletaElLimiteConLaSiguiente() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(1, "mantenimiento.programado", "{}"), (GetResponse) null);
        when(channel.basicGet(DLQ_NOTIF, false)).thenReturn(
                mensajeMuerto(7, COLA_NOTIF, "mantenimiento.completado", "{}"), (GetResponse) null);

        List<MensajeDlq> mensajes = service.listar(20);

        assertThat(mensajes).hasSize(2);
        assertThat(mensajes.get(0).xDeath().get(0).queue()).isEqualTo(COLA_ORIGEN);
        assertThat(mensajes.get(1).xDeath().get(0).queue()).isEqualTo(COLA_NOTIF);
        verify(channel).basicNack(1L, false, true);
        verify(channel).basicNack(7L, false, true);
    }

    // ---------------------------------------------------------------- reprocesar

    @Test
    void reprocesarRepublicaSoloEnLaColaDondeMurioViaExchangePorDefectoYHaceAckDespues() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(rabbitAdmin.getQueueInfo(COLA_ORIGEN)).thenReturn(new QueueInformation(COLA_ORIGEN, 0, 1));
        String body = "{\"mantenimientoId\":9,\"estado\":\"COMPLETADO\"}";
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(5, "mantenimiento.completado", body), null);

        ResultadoReproceso resultado = service.reprocesar(10, DLQ);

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
        // Ni el exchange de mantenimientos (duplicaría la notificación) ni la routing key de dead-letter (la DLQ).
        verify(channel, never()).basicPublish(eq(EXCHANGE), anyString(), any(), any());
        verify(channel, never()).basicPublish(anyString(), eq("mantenimiento.completado"), any(), any());
        verify(channel, never()).basicPublish(anyString(), eq(DLQ), any(), any());
        // Con ?cola= solo se toca esa DLQ.
        verify(channel, never()).basicGet(eq(DLQ_NOTIF), anyBoolean());
    }

    @Test
    void reprocesarSinColaAtiendeCadaDlqYDevuelveCadaMensajeASuPropiaColaDeOrigen() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(rabbitAdmin.getQueueInfo(COLA_ORIGEN)).thenReturn(new QueueInformation(COLA_ORIGEN, 0, 1));
        when(rabbitAdmin.getQueueInfo(COLA_NOTIF)).thenReturn(new QueueInformation(COLA_NOTIF, 0, 1));
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(1, "mantenimiento.programado", "{}"), (GetResponse) null);
        when(channel.basicGet(DLQ_NOTIF, false)).thenReturn(
                mensajeMuerto(2, COLA_NOTIF, "mantenimiento.completado", "{}"), (GetResponse) null);

        ResultadoReproceso resultado = service.reprocesar(10);

        assertThat(resultado).isEqualTo(new ResultadoReproceso(2, 0));
        verify(channel).basicPublish(eq(""), eq(COLA_ORIGEN), any(), any());
        verify(channel).basicPublish(eq(""), eq(COLA_NOTIF), any(), any());
        verify(channel).basicAck(1L, false);
        verify(channel).basicAck(2L, false);
    }

    @Test
    void elLimiteDeReprocesoEsTotalYNoPorDlq() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(rabbitAdmin.getQueueInfo(COLA_ORIGEN)).thenReturn(new QueueInformation(COLA_ORIGEN, 0, 1));
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(1, "mantenimiento.programado", "{}"));

        ResultadoReproceso resultado = service.reprocesar(1);

        assertThat(resultado.reprocesados()).isEqualTo(1);
        verify(channel, never()).basicGet(eq(DLQ_NOTIF), anyBoolean());
    }

    @Test
    void siLaColaDestinoNoExisteNoPublicaYDejaElMensajeEnLaDlq() throws Exception {
        ejecutarCallbacksConCanalSimulado();
        when(rabbitAdmin.getQueueInfo(COLA_ORIGEN)).thenReturn(null);
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(6, "mantenimiento.programado", "{}"), (GetResponse) null);

        ResultadoReproceso resultado = service.reprocesar(10, DLQ);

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

        ResultadoReproceso resultado = service.reprocesar(10, DLQ);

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

        ResultadoReproceso resultado = service.reprocesar(10, DLQ);

        assertThat(resultado).isEqualTo(new ResultadoReproceso(0, 1));
        verify(channel, never()).basicPublish(anyString(), anyString(), any(), any());
        verify(channel).basicNack(3L, false, true);
    }

    // ---------------------------------------------------------------- purgar

    @Test
    void purgarSinColaVaciaTodasLasDlqYSumaLosEliminados() {
        when(rabbitAdmin.purgeQueue(DLQ)).thenReturn(4);
        when(rabbitAdmin.purgeQueue(DLQ_NOTIF)).thenReturn(1);

        assertThat(service.purgar()).isEqualTo(5);
    }

    // ---------------------------------------------------------------- DLQ que todavía no existe

    /** Lo que lanza Spring AMQP cuando el broker responde 404 a una operación sobre una cola inexistente. */
    private static org.springframework.amqp.AmqpIOException colaInexistente() {
        com.rabbitmq.client.ShutdownSignalException senal = new com.rabbitmq.client.ShutdownSignalException(false, false,
                new com.rabbitmq.client.impl.AMQImpl.Channel.Close(404, "NOT_FOUND - no queue", 50, 10), null);
        return new org.springframework.amqp.AmqpIOException(new java.io.IOException("channel error", senal));
    }

    @Test
    void purgarSinColaSaltaLasDlqQueTodaviaNoExistenEnElBroker() {
        when(rabbitAdmin.purgeQueue(DLQ)).thenReturn(4);
        when(rabbitAdmin.purgeQueue(DLQ_NOTIF)).thenThrow(colaInexistente());

        assertThat(service.purgar()).isEqualTo(4);
    }

    @Test
    void listarSinColaTratarComoVaciaUnaDlqInexistenteSinPerderLasDemas() throws Exception {
        List<ChannelCallback<?>> llamadas = new java.util.ArrayList<>();
        when(rabbitTemplate.execute(any())).thenAnswer(inv -> {
            llamadas.add(inv.getArgument(0));
            if (llamadas.size() == 2) {
                throw colaInexistente(); // la segunda DLQ no existe
            }
            return ((ChannelCallback<?>) inv.getArgument(0)).doInRabbit(channel);
        });
        when(channel.basicGet(DLQ, false)).thenReturn(mensajeMuerto(1, "mantenimiento.programado", "{}"), (GetResponse) null);

        assertThat(service.listar(20)).hasSize(1);
    }

    @Test
    void siElBrokerEstaCaidoElErrorSePropagaEnVezDeTratarseComoDlqVacia() {
        when(rabbitAdmin.purgeQueue(DLQ)).thenThrow(
                new org.springframework.amqp.AmqpConnectException(new java.net.ConnectException("Connection refused")));

        assertThatThrownBy(() -> service.purgar()).isInstanceOf(org.springframework.amqp.AmqpConnectException.class);
    }

    @Test
    void purgarConColaVaciaSoloEsaDlq() {
        when(rabbitAdmin.purgeQueue(DLQ)).thenReturn(4);

        assertThat(service.purgar(COLA_ORIGEN)).isEqualTo(4);
        verify(rabbitAdmin).purgeQueue(DLQ);
        verify(rabbitAdmin, never()).purgeQueue(DLQ_NOTIF);
    }
}
