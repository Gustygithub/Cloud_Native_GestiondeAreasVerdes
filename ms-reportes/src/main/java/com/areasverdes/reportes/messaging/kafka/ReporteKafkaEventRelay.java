package com.areasverdes.reportes.messaging.kafka;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Puente entre el dominio y Kafka: ReporteService publica un {@link ReporteKafkaEvent} como
 * ApplicationEvent DENTRO de su transacción y aquí se envía a Kafka recién DESPUÉS del commit.
 * Con rollback no sale nada; fallbackExecution permite publicar también fuera de una transacción.
 *
 * El envío NO corre en el hilo que confirmó la transacción (hilo HTTP o consumidor RabbitMQ de
 * MantenimientoEventListener → cambiarEstadoLote), sino en un hilo propio con cola acotada. Con el
 * clúster caído, send() puede bloquearse hasta max.block.ms esperando metadata: ese bloqueo queda
 * en el hilo de Kafka y no retrasa la respuesta HTTP ni el ack de RabbitMQ. Un único hilo conserva
 * el orden de los eventos (y con él el orden por área dentro de cada partición). Si la cola se
 * llena (caída prolongada), el evento se descarta, se registra y se cuenta en las métricas.
 *
 * A diferencia de RabbitMQ (Transactional Outbox con confirms), el stream de Kafka es analítico:
 * se prioriza no bloquear el caso de uso por sobre la entrega garantizada (ver ReporteKafkaProducer).
 */
@Component
public class ReporteKafkaEventRelay {

    private static final Logger log = LoggerFactory.getLogger(ReporteKafkaEventRelay.class);

    private final ReporteKafkaProducer producer;
    private final ExecutorService executor;

    @Autowired
    public ReporteKafkaEventRelay(ReporteKafkaProducer producer,
                                  @Value("${app.kafka.productor.capacidad-cola:1000}") int capacidadCola) {
        this(producer, crearExecutor(capacidadCola));
    }

    ReporteKafkaEventRelay(ReporteKafkaProducer producer, ExecutorService executor) {
        this.producer = producer;
        this.executor = executor;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void alConfirmarTransaccion(ReporteKafkaEvent evento) {
        try {
            executor.execute(() -> producer.publicar(evento));
        } catch (RejectedExecutionException e) {
            producer.registrarDescartado(evento, "cola de publicación llena o cerrada");
        }
    }

    /** Al apagar, se intenta vaciar la cola antes de que se cierre el productor de Kafka. */
    @PreDestroy
    void detener() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                int pendientes = executor.shutdownNow().size();
                log.warn("[Kafka] Apagado: {} evento(s) sin publicar en {}", pendientes, KafkaTopics.REPORTES_EVENTOS);
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    private static ExecutorService crearExecutor(int capacidadCola) {
        AtomicInteger contador = new AtomicInteger();
        return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(Math.max(1, capacidadCola)),
                r -> {
                    Thread t = new Thread(r, "kafka-pub-" + contador.incrementAndGet());
                    t.setDaemon(true);
                    return t;
                },
                new ThreadPoolExecutor.AbortPolicy());
    }
}
