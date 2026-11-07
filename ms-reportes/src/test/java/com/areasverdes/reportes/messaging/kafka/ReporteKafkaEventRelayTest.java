package com.areasverdes.reportes.messaging.kafka;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * El relay no ejecuta el envío en el hilo que confirmó la transacción: con un send() bloqueado
 * (clúster caído, esperando metadata hasta max.block.ms) el caso de uso —p. ej. cambiarEstadoLote
 * desde el consumidor RabbitMQ— no tarda N × max.block.ms.
 */
class ReporteKafkaEventRelayTest {

    private static final long BLOQUEO_MS = 2_000;

    private static ReporteKafkaEvent evento(long reporteId) {
        return new ReporteKafkaEvent("e-" + reporteId, ReporteKafkaEvent.TIPO_ESTADO_CAMBIADO, Instant.now(), 1,
                "ms-reportes", reporteId, 3L, "Plaza", "PODA", "PENDIENTE", "EN_MANTENIMIENTO");
    }

    @Test
    void unEnvioBloqueadoNoRetrasaAlHiloQueConfirmoLaTransaccion() throws Exception {
        ReporteKafkaProducer producer = mock(ReporteKafkaProducer.class);
        CountDownLatch liberar = new CountDownLatch(1);
        List<Long> publicados = new CopyOnWriteArrayList<>();
        doAnswer(inv -> {
            liberar.await(BLOQUEO_MS, TimeUnit.MILLISECONDS); // simula max.block.ms
            publicados.add(inv.<ReporteKafkaEvent>getArgument(0).reporteId());
            return null;
        }).when(producer).publicar(any());
        ReporteKafkaEventRelay relay = new ReporteKafkaEventRelay(producer, 100);

        long inicio = System.nanoTime();
        for (long i = 1; i <= 5; i++) {   // un lote de 5 reportes
            relay.alConfirmarTransaccion(evento(i));
        }
        Duration duracion = Duration.ofNanos(System.nanoTime() - inicio);

        assertThat(duracion).isLessThan(Duration.ofMillis(BLOQUEO_MS)); // y no 5 × BLOQUEO_MS
        liberar.countDown();
        relay.detener();
        // Un único hilo de publicación conserva el orden de los eventos.
        assertThat(publicados).containsExactly(1L, 2L, 3L, 4L, 5L);
    }

    @Test
    void conLaColaLlenaElEventoSeDescartaYSeCuentaSinBloquear() throws Exception {
        ReporteKafkaProducer producer = mock(ReporteKafkaProducer.class);
        CountDownLatch liberar = new CountDownLatch(1);
        CountDownLatch enCurso = new CountDownLatch(1);
        doAnswer(inv -> {
            enCurso.countDown();
            liberar.await(BLOQUEO_MS, TimeUnit.MILLISECONDS);
            return null;
        }).when(producer).publicar(any());
        ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(1));
        ReporteKafkaEventRelay relay = new ReporteKafkaEventRelay(producer, executor);

        relay.alConfirmarTransaccion(evento(1)); // en curso (bloqueado)
        enCurso.await(1, TimeUnit.SECONDS);
        relay.alConfirmarTransaccion(evento(2)); // en cola
        relay.alConfirmarTransaccion(evento(3)); // cola llena → descartado

        verify(producer).registrarDescartado(any(), anyString());
        liberar.countDown();
        relay.detener();
    }
}
