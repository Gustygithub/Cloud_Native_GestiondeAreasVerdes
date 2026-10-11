package com.areasverdes.reportes.outbox;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.ConnectException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** OutboxRelay sin broker: RabbitTemplate simulado que contesta ack, nack, return o nada (timeout). */
@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class OutboxRelayTest {

    @Mock private OutboxEventoRepository repository;
    @Mock private RabbitTemplate rabbitTemplate;

    private OutboxRelay relay;
    private final List<OutboxEvento> enOutbox = new ArrayList<>();

    @BeforeEach
    void setUp() {
        // timeout del confirm corto (100 ms) para que el caso "sin confirm" no demore el test
        relay = new OutboxRelay(repository, rabbitTemplate,
                new OutboxProperties(true, true, 2000, 100, 3, 60000, 7, 3600000, 60000));
        lenient().when(repository.findTop200ByEstadoInOrderByIdAsc(any())).thenAnswer(inv -> List.copyOf(enOutbox));
        lenient().when(repository.save(any(OutboxEvento.class))).thenAnswer(inv -> inv.getArgument(0));
    }

    private OutboxEvento evento(long id, String agregado) {
        OutboxEvento e = new OutboxEvento("ex", "rk." + id, "{\"id\":" + id + "}", "com.Ejemplo", agregado);
        e.setId(id);
        enOutbox.add(e);
        return e;
    }

    /** El broker responde a cada send con lo que haga el Consumer sobre el CorrelationData. */
    private void brokerResponde(Consumer<CorrelationData> respuesta) {
        doAnswer(inv -> {
            respuesta.accept(inv.getArgument(3));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
    }

    private static void ack(CorrelationData cd) {
        cd.getFuture().complete(new CorrelationData.Confirm(true, null));
    }

    @Test
    void conAckSeMarcaEnviado() {
        OutboxEvento e = evento(1, "agg:1");
        brokerResponde(OutboxRelayTest::ack);

        relay.procesar();

        assertThat(e.getEstado()).isEqualTo(EstadoOutbox.ENVIADO);
        assertThat(e.getEnviadoEn()).isNotNull();
        assertThat(e.getIntentos()).isZero();
        verify(rabbitTemplate).send(eq("ex"), eq("rk.1"), any(Message.class), any(CorrelationData.class));
    }

    @Test
    void conNackQuedaPendienteConUnIntentoMasYBackoff() {
        OutboxEvento e = evento(1, "agg:1");
        brokerResponde(cd -> cd.getFuture().complete(new CorrelationData.Confirm(false, "disco lleno")));

        relay.procesar();

        assertThat(e.getEstado()).isEqualTo(EstadoOutbox.PENDIENTE);
        assertThat(e.getIntentos()).isEqualTo(1);
        assertThat(e.getUltimoError()).isEqualTo("nack: disco lleno");
        assertThat(e.getProximoIntentoEn()).isAfter(Instant.now());
    }

    @Test
    void conReturnQuedaPendienteAunqueElBrokerHagaAck(CapturedOutput salida) {
        OutboxEvento e = evento(1, "agg:1");
        brokerResponde(cd -> {
            // RabbitMQ manda el return y DESPUÉS el ack: el ack solo no alcanza.
            cd.setReturned(new ReturnedMessage(new Message(new byte[0], new MessageProperties()), 312, "NO_ROUTE", "ex", "rk.1"));
            ack(cd);
        });

        relay.procesar();

        assertThat(e.getEstado()).isEqualTo(EstadoOutbox.PENDIENTE);
        assertThat(e.getIntentos()).isEqualTo(1);
        assertThat(e.getUltimoError()).isEqualTo("return 312 NO_ROUTE (ex/rk.1)");
    }

    @Test
    void sinConfirmDentroDelTimeoutQuedaPendienteConUnIntentoMas() {
        OutboxEvento e = evento(1, "agg:1");
        brokerResponde(cd -> { /* el broker nunca confirma */ });

        relay.procesar();

        assertThat(e.getEstado()).isEqualTo(EstadoOutbox.PENDIENTE);
        assertThat(e.getIntentos()).isEqualTo(1);
        assertThat(e.getUltimoError()).startsWith("timeout");
    }

    @Test
    void alLlegarAlMaximoDeIntentosPasaAFallido(CapturedOutput salida) {
        OutboxEvento e = evento(1, "agg:1");
        brokerResponde(cd -> cd.getFuture().complete(new CorrelationData.Confirm(false, "rechazado")));

        // Ya falló 2 veces (máximo configurado en 3) y su backoff venció.
        e.registrarFallo("nack: previo", 3, null);
        e.registrarFallo("nack: previo", 3, null);
        relay.procesar();

        assertThat(e.getEstado()).isEqualTo(EstadoOutbox.FALLIDO);
        assertThat(e.getIntentos()).isEqualTo(3);
        assertThat(salida.getOut()).contains("[OUTBOX] Evento #1 FALLIDO tras 3 intentos");
    }

    @Test
    void siElBrokerLanzaExcepcionElRelaySigueYNoCuentaIntentos(CapturedOutput salida) {
        OutboxEvento e = evento(1, "agg:1");
        doThrow(new AmqpConnectException(new ConnectException("Connection refused")))
                .when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        assertThatCode(() -> relay.procesar()).doesNotThrowAnyException();
        assertThatCode(() -> relay.procesar()).doesNotThrowAnyException();

        assertThat(e.getEstado()).isEqualTo(EstadoOutbox.PENDIENTE);
        assertThat(e.getIntentos()).isZero(); // un broker caído no es culpa del evento
        String log = salida.getOut();
        assertThat(log.split("Broker no disponible", -1)).hasSize(2); // se avisa UNA sola vez

        brokerResponde(OutboxRelayTest::ack);
        relay.procesar();

        assertThat(e.getEstado()).isEqualTo(EstadoOutbox.ENVIADO);
        assertThat(salida.getOut()).contains("[OUTBOX] Conexión con el broker restablecida");
    }

    @Test
    void unEventoNoSaleSiHayUnoAnteriorDelMismoAgregadoSinEnviar() {
        OutboxEvento primero = evento(1, "agg:A");
        OutboxEvento segundoMismoAgregado = evento(2, "agg:A");
        OutboxEvento otroAgregado = evento(3, "agg:B");
        brokerResponde(cd -> {
            if (cd.getId().endsWith("-1")) {
                cd.getFuture().complete(new CorrelationData.Confirm(false, "rechazado"));
            } else {
                ack(cd);
            }
        });

        relay.procesar();

        assertThat(primero.getEstado()).isEqualTo(EstadoOutbox.PENDIENTE);
        assertThat(segundoMismoAgregado.getIntentos()).isZero();
        verify(rabbitTemplate, never()).send(eq("ex"), eq("rk.2"), any(Message.class), any(CorrelationData.class));
        assertThat(otroAgregado.getEstado()).isEqualTo(EstadoOutbox.ENVIADO);
    }

    @Test
    void unEventoEnBackoffNoSeReintentaAntesDeTiempo() {
        OutboxEvento e = evento(1, "agg:1");
        e.registrarFallo("nack: x", 10, Instant.now().plusSeconds(60));

        relay.procesar();

        verify(rabbitTemplate, never()).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
        assertThat(e.getIntentos()).isEqualTo(1);
    }

    @Test
    void elMensajeLlevaContentTypeJsonMessageIdEstableYTypeId() {
        evento(7, "agg:7");
        List<Message> enviados = new ArrayList<>();
        doAnswer(inv -> {
            enviados.add(inv.getArgument(2));
            ack(inv.getArgument(3));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        relay.procesar();

        MessageProperties p = enviados.get(0).getMessageProperties();
        assertThat(p.getContentType()).isEqualTo("application/json");
        assertThat(p.getMessageId()).isEqualTo("outbox-reportes-7");
        assertThat((String) p.getHeader("__TypeId__")).isEqualTo("com.Ejemplo");
    }
}
