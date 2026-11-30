package com.areasverdes.reportes.mensajeria;

import com.areasverdes.reportes.outbox.OutboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.net.ConnectException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class MensajeriaMonitorTest {

    private static final String REPORTES = "reportes.mantenimiento.queue";
    private static final String NOTIF = "notificaciones.completado.queue";
    private static final String DLQ = "reportes.mantenimiento.queue.dlq";
    private static final String DLQ_NOTIF = "notificaciones.completado.queue.dlq";

    @Mock
    private AmqpAdmin amqpAdmin;
    @Mock
    private OutboxService outboxService;

    private MensajeriaMonitor monitor;

    @BeforeEach
    void setUp() {
        monitor = new MensajeriaMonitor(amqpAdmin, new MensajeriaMonitorProperties(true, 30000, 0, 100, 1,
                List.of("reportes.mantenimiento.queue", "notificaciones.completado.queue")),
                new DlqProperties(List.of(DLQ, DLQ_NOTIF)), new DlqLock(), outboxService);
    }

    private void colas(int reportes, int consReportes, int notif, int consNotif, int dlq) {
        colas(reportes, consReportes, notif, consNotif, dlq, 0);
    }

    private void colas(int reportes, int consReportes, int notif, int consNotif, int dlq, int dlqNotif) {
        // doReturn (y no when) para poder re-stubear aunque el mock esté configurado para lanzar.
        doReturn(new QueueInformation(REPORTES, reportes, consReportes)).when(amqpAdmin).getQueueInfo(REPORTES);
        doReturn(new QueueInformation(NOTIF, notif, consNotif)).when(amqpAdmin).getQueueInfo(NOTIF);
        doReturn(new QueueInformation(DLQ, dlq, 0)).when(amqpAdmin).getQueueInfo(DLQ);
        doReturn(new QueueInformation(DLQ_NOTIF, dlqNotif, 0)).when(amqpAdmin).getQueueInfo(DLQ_NOTIF);
    }

    private static int ocurrencias(String texto, String buscado) {
        return texto.split(java.util.regex.Pattern.quote(buscado), -1).length - 1;
    }

    @Test
    void todoSanoNoGeneraAlertas(CapturedOutput salida) {
        colas(0, 1, 0, 1, 0);

        EstadoMensajeria estado = monitor.revisar();

        assertThat(estado.brokerDisponible()).isTrue();
        assertThat(estado.alertas()).isEmpty();
        // 2 colas de trabajo + una DLQ por cada una.
        assertThat(estado.colas()).extracting(EstadoCola::nombre, EstadoCola::tipo)
                .containsExactly(
                        tuple(REPORTES, "trabajo"),
                        tuple(NOTIF, "trabajo"),
                        tuple(DLQ, "dlq"),
                        tuple(DLQ_NOTIF, "dlq"));
        assertThat(salida.getOut()).doesNotContain("[ALERTA]");
    }

    @Test
    void dlqConMensajesDisparaLaAlertaUnaSolaVezYLuegoLaRecuperacion(CapturedOutput salida) {
        colas(0, 1, 0, 1, 3);
        monitor.revisar();
        monitor.revisar(); // mismo estado: no se repite

        assertThat(ocurrencias(salida.getOut(), "[ALERTA] DLQ " + DLQ + " con 3 mensajes sin procesar")).isEqualTo(1);
        assertThat(monitor.ultimoEstado().alertas()).containsExactly("[ALERTA] DLQ " + DLQ + " con 3 mensajes sin procesar");

        colas(0, 1, 0, 1, 0);
        EstadoMensajeria recuperado = monitor.revisar();

        assertThat(recuperado.alertas()).isEmpty();
        assertThat(ocurrencias(salida.getOut(), "[RECUPERADO] DLQ " + DLQ + " sin mensajes pendientes")).isEqualTo(1);
    }

    @Test
    void cadaDlqAlertaPorSeparadoYSeRecuperaPorSeparado(CapturedOutput salida) {
        colas(0, 1, 0, 1, 2, 5);

        EstadoMensajeria estado = monitor.revisar();

        assertThat(estado.alertas()).containsExactly(
                "[ALERTA] DLQ " + DLQ + " con 2 mensajes sin procesar",
                "[ALERTA] DLQ " + DLQ_NOTIF + " con 5 mensajes sin procesar");

        // Se vacía solo la de notificaciones: la otra sigue alertando y no se repite su aviso.
        colas(0, 1, 0, 1, 2, 0);
        EstadoMensajeria parcial = monitor.revisar();

        assertThat(parcial.alertas()).containsExactly("[ALERTA] DLQ " + DLQ + " con 2 mensajes sin procesar");
        assertThat(salida.getOut()).contains("[RECUPERADO] DLQ " + DLQ_NOTIF + " sin mensajes pendientes")
                .doesNotContain("[RECUPERADO] DLQ " + DLQ + " sin mensajes");
        assertThat(ocurrencias(salida.getOut(), "[ALERTA] DLQ " + DLQ + " con 2")).isEqualTo(1);
    }

    @Test
    void acumulacionYColaSinConsumidoresGeneranSusAlertas(CapturedOutput salida) {
        colas(150, 1, 0, 0, 0);

        EstadoMensajeria estado = monitor.revisar();

        assertThat(estado.alertas()).hasSize(2);
        assertThat(salida.getOut())
                .contains("[ALERTA] Acumulación en " + REPORTES)
                .contains("[ALERTA] " + NOTIF + " sin consumidores");

        colas(10, 1, 0, 2, 0);
        monitor.revisar();

        assertThat(salida.getOut())
                .contains("[RECUPERADO] " + REPORTES + " volvió bajo el umbral de acumulación")
                .contains("[RECUPERADO] " + NOTIF + " tiene consumidores nuevamente");
    }

    @Test
    void siElBrokerNoRespondeRegistraLaAlertaSinLanzarYLuegoSeRecupera(CapturedOutput salida) {
        when(amqpAdmin.getQueueInfo(anyString())).thenThrow(new AmqpConnectException(new ConnectException("Connection refused")));

        assertThatCode(() -> monitor.revisar()).doesNotThrowAnyException();
        EstadoMensajeria caido = monitor.revisar();

        assertThat(caido.brokerDisponible()).isFalse();
        assertThat(caido.alertas()).singleElement().asString().startsWith("[ALERTA] No se puede conectar con RabbitMQ");
        assertThat(ocurrencias(salida.getOut(), "[ALERTA] No se puede conectar con RabbitMQ")).isEqualTo(1);

        colas(0, 1, 0, 1, 0);
        EstadoMensajeria ok = monitor.revisar();

        assertThat(ok.brokerDisponible()).isTrue();
        assertThat(salida.getOut()).contains("[RECUPERADO] Conexión con RabbitMQ restablecida");
    }

    @Test
    void colaNoDeclaradaSeReportaComoInexistente() {
        when(amqpAdmin.getQueueInfo(REPORTES)).thenReturn(null);
        when(amqpAdmin.getQueueInfo(NOTIF)).thenReturn(new QueueInformation(NOTIF, 0, 1));
        when(amqpAdmin.getQueueInfo(DLQ)).thenReturn(null);

        EstadoMensajeria estado = monitor.revisar();

        assertThat(estado.colas().get(0).existe()).isFalse();
        assertThat(estado.alertas()).containsExactly("[ALERTA] " + REPORTES + " sin consumidores");
    }

    @Test
    void outboxConPendientesAntiguosGeneraAlertaAunqueElBrokerEsteCaido(CapturedOutput salida) {
        when(amqpAdmin.getQueueInfo(anyString())).thenThrow(new AmqpConnectException(new ConnectException("Connection refused")));
        when(outboxService.pendientesAntiguos()).thenReturn(3L, 0L);

        EstadoMensajeria conPendientes = monitor.revisar();

        assertThat(conPendientes.alertas()).contains("[ALERTA] Outbox con 3 eventos pendientes hace más de 1 minuto");
        assertThat(salida.getOut()).contains("[ALERTA] Outbox con 3 eventos pendientes hace más de 1 minuto");

        monitor.revisar();
        assertThat(salida.getOut()).contains("[RECUPERADO] Outbox sin eventos pendientes antiguos");
    }
}
