package com.areasverdes.reportes.mensajeria;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Envelope;
import com.rabbitmq.client.GetResponse;
import com.areasverdes.reportes.outbox.OutboxService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.ChannelCallback;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Regresión de la condición de carrera: mientras una inspección tiene mensajes de la DLQ
 * momentáneamente "unacked" (fuera de la cola), ni el conteo ni el monitor deben leer la DLQ,
 * porque getQueueInfo solo cuenta los mensajes "ready" y verían 0.
 */
@ExtendWith(MockitoExtension.class)
class DlqLockConcurrenciaTest {

    private static final String DLQ = "reportes.mantenimiento.queue.dlq";

    @Mock private RabbitTemplate rabbitTemplate;
    @Mock private AmqpAdmin amqpAdmin;
    @Mock private Channel channel;

    private final ExecutorService hilos = Executors.newFixedThreadPool(3);

    @AfterEach
    void cerrar() {
        hilos.shutdownNow();
    }

    private static GetResponse mensaje() {
        AMQP.BasicProperties props = new AMQP.BasicProperties.Builder().contentType("application/json").build();
        return new GetResponse(new Envelope(1, false, "areas.mantenimiento.dlx", DLQ),
                props, "{}".getBytes(StandardCharsets.UTF_8), 0);
    }

    @Test
    void elConteoNoSeLeeMientrasUnaInspeccionEstaEnCurso() throws Exception {
        DlqLock lock = new DlqLock();
        // Una sola DLQ configurada: el escenario es el mismo que con varias (el lock cubre toda la operación).
        DlqProperties dlqProps = new DlqProperties(List.of(DLQ));
        DlqAdminService service = new DlqAdminService(rabbitTemplate, amqpAdmin, new ObjectMapper(), lock, dlqProps);
        MensajeriaMonitor monitor = new MensajeriaMonitor(amqpAdmin,
                new MensajeriaMonitorProperties(true, 30000, 0, 100, 1,
                List.of("reportes.mantenimiento.queue", "notificaciones.completado.queue")), dlqProps, lock, mock(OutboxService.class));

        CountDownLatch inspeccionEnCurso = new CountDownLatch(1);
        CountDownLatch liberarInspeccion = new CountDownLatch(1);
        AtomicBoolean mensajeFueraDeLaCola = new AtomicBoolean(false);
        List<Boolean> conteoVioMensajeFuera = new CopyOnWriteArrayList<>();
        AtomicInteger llamadasBasicGet = new AtomicInteger();

        when(rabbitTemplate.execute(any())).thenAnswer(inv -> ((ChannelCallback<?>) inv.getArgument(0)).doInRabbit(channel));
        // 1.ª llamada: saca el mensaje (queda unacked) y se "queda pensando" hasta que el test la libere.
        when(channel.basicGet(DLQ, false)).thenAnswer(inv -> {
            if (llamadasBasicGet.incrementAndGet() > 1) {
                return null;
            }
            mensajeFueraDeLaCola.set(true);
            inspeccionEnCurso.countDown();
            liberarInspeccion.await(5, TimeUnit.SECONDS);
            return mensaje();
        });
        // basicNack(requeue=true): el mensaje vuelve a estar "ready".
        doAnswer(inv -> { mensajeFueraDeLaCola.set(false); return null; })
                .when(channel).basicNack(anyLong(), anyBoolean(), anyBoolean());
        // Cada lectura de la DLQ registra si ocurrió con el mensaje fuera de la cola.
        when(amqpAdmin.getQueueInfo(DLQ)).thenAnswer(inv -> {
            conteoVioMensajeFuera.add(mensajeFueraDeLaCola.get());
            return new QueueInformation(DLQ, 1, 0);
        });
        when(amqpAdmin.getQueueInfo("reportes.mantenimiento.queue"))
                .thenReturn(new QueueInformation("reportes.mantenimiento.queue", 0, 1));
        when(amqpAdmin.getQueueInfo("notificaciones.completado.queue"))
                .thenReturn(new QueueInformation("notificaciones.completado.queue", 0, 1));

        Future<List<MensajeDlq>> inspeccion = hilos.submit(() -> service.listar(20));
        assertThat(inspeccionEnCurso.await(5, TimeUnit.SECONDS)).isTrue();

        // Con la inspección a mitad de camino, el panel pide el conteo y el monitor revisa.
        Future<Long> conteo = hilos.submit(() -> service.contar());
        Future<EstadoMensajeria> revision = hilos.submit(monitor::revisar);
        Thread.sleep(300);

        assertThat(lock.estaTomado()).isTrue();
        assertThat(conteo.isDone()).isFalse();
        assertThat(revision.isDone()).isFalse();
        verify(amqpAdmin, never()).getQueueInfo(DLQ);

        liberarInspeccion.countDown();

        assertThat(inspeccion.get(5, TimeUnit.SECONDS)).hasSize(1);
        assertThat(conteo.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(revision.get(5, TimeUnit.SECONDS).alertas())
                .contains("[ALERTA] DLQ " + DLQ + " con 1 mensajes sin procesar");
        assertThat(conteoVioMensajeFuera).hasSize(2).containsOnly(false);
    }
}
