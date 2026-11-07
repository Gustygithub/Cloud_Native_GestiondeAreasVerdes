package com.areasverdes.areas.messaging.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Publica en Kafka los eventos de kafka_outbox_evento y borra cada fila SOLO cuando el broker
 * confirma la escritura (acks=all + idempotencia). Ante un error (clúster caído, timeout de
 * metadata o de entrega) la fila queda, suma un intento y se reintenta con backoff exponencial
 * (2 s, 4 s, 8 s… hasta app.kafka.outbox.backoff-maximo-ms), sin tope: es el stream de auditoría.
 *
 * - Corre en su PROPIO hilo ("kafka-outbox-relay"): ni el hilo HTTP ni el scheduler compartido
 *   (que usa el OutboxRelay de RabbitMQ) se bloquean esperando a Kafka (max.block.ms).
 * - Orden: un evento no sale si hay uno anterior de la MISMA clave (área) sin publicar.
 * - Entrega al menos una vez: si el proceso muere tras el ack y antes de borrar la fila, el evento
 *   se reenvía con el mismo eventId y los consumidores lo descartan como duplicado.
 */
@Component
public class KafkaOutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(KafkaOutboxRelay.class);
    private static final long BACKOFF_INICIAL_MS = 2_000;

    private final KafkaOutboxEventoRepository repository;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final boolean habilitado;
    private final long timeoutEnvioMs;
    private final long backoffMaximoMs;

    private final ReentrantLock enCurso = new ReentrantLock();
    private final AtomicBoolean otraPasada = new AtomicBoolean(false);
    private final AtomicLong fallosDeEnvio = new AtomicLong();
    private final ExecutorService ejecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kafka-outbox-relay");
        t.setDaemon(true);
        return t;
    });

    public KafkaOutboxRelay(KafkaOutboxEventoRepository repository,
                            KafkaTemplate<String, Object> kafkaTemplate,
                            ObjectMapper objectMapper,
                            @Value("${app.kafka.habilitado:true}") boolean habilitado,
                            @Value("${app.kafka.outbox.timeout-envio-ms:30000}") long timeoutEnvioMs,
                            @Value("${app.kafka.outbox.backoff-maximo-ms:60000}") long backoffMaximoMs) {
        this.repository = repository;
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.habilitado = habilitado;
        this.timeoutEnvioMs = timeoutEnvioMs;
        this.backoffMaximoMs = backoffMaximoMs;
    }

    /** Pide una pasada en segundo plano (tras un commit) sin bloquear al que llama. */
    public void solicitarEnvio() {
        if (habilitado && !ejecutor.isShutdown()) {
            ejecutor.execute(this::procesar);
        }
    }

    /** Red de seguridad: retoma pendientes de reinicios o de fallos anteriores. */
    @Scheduled(fixedDelayString = "${app.kafka.outbox.intervalo-ms:5000}",
            initialDelayString = "${app.kafka.outbox.intervalo-ms:5000}")
    public void ciclo() {
        solicitarEnvio(); // delega en su hilo: no ocupa el scheduler compartido con el outbox RabbitMQ
    }

    /** Una pasada por los pendientes. Si ya hay una en curso, se pide que repita al terminar. */
    public void procesar() {
        if (!enCurso.tryLock()) {
            otraPasada.set(true);
            return;
        }
        try {
            do {
                otraPasada.set(false);
                pasada();
            } while (otraPasada.get());
        } catch (RuntimeException e) {
            log.error("[KAFKA OUTBOX] Error inesperado en el relay: {}", e.toString());
        } finally {
            enCurso.unlock();
        }
    }

    private void pasada() {
        List<KafkaOutboxEvento> pendientes = repository.findTop200ByOrderByIdAsc();
        Set<String> bloqueadas = new HashSet<>();
        Instant ahora = Instant.now();

        for (KafkaOutboxEvento evento : pendientes) {
            if (bloqueadas.contains(evento.getClave())) {
                continue;
            }
            if (evento.getProximoIntentoEn() != null && evento.getProximoIntentoEn().isAfter(ahora)) {
                bloqueadas.add(evento.getClave());
                continue;
            }
            try {
                RecordMetadata meta = publicar(evento);
                repository.deleteById(evento.getId());
                log.info("[KAFKA] {} publicado: topic={} partition={} offset={} key={} eventId={}",
                        evento.getTipo(), meta.topic(), meta.partition(), meta.offset(),
                        evento.getClave(), evento.getEventId());
            } catch (Exception e) {
                bloqueadas.add(evento.getClave());
                registrarFallo(evento, e);
                if (Thread.currentThread().isInterrupted()) {
                    return;
                }
            }
        }
    }

    private RecordMetadata publicar(KafkaOutboxEvento evento) throws Exception {
        MantenimientoKafkaEvent valor = objectMapper.readValue(evento.getPayload(), MantenimientoKafkaEvent.class);
        try {
            return kafkaTemplate.send(evento.getTopico(), evento.getClave(), valor)
                    .get(timeoutEnvioMs, TimeUnit.MILLISECONDS)
                    .getRecordMetadata();
        } catch (ExecutionException e) {
            throw e.getCause() instanceof Exception causa ? causa : e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw e;
        } catch (TimeoutException e) {
            throw new TimeoutException("sin ack de Kafka en " + timeoutEnvioMs + " ms");
        }
    }

    private void registrarFallo(KafkaOutboxEvento evento, Exception error) {
        long espera = Math.min(backoffMaximoMs, BACKOFF_INICIAL_MS << Math.min(evento.getIntentos(), 20));
        String detalle = error.getClass().getSimpleName() + ": " + error.getMessage();
        evento.registrarFallo(detalle, Instant.now().plusMillis(espera));
        repository.save(evento);
        long total = fallosDeEnvio.incrementAndGet();
        log.warn("[KAFKA OUTBOX] No se pudo publicar {} (eventId {}, intento {}): {}; se reintenta en {} s "
                        + "(fallos de envío acumulados: {})",
                evento.getTipo(), evento.getEventId(), evento.getIntentos(), detalle, espera / 1000, total);
    }

    /** Cantidad de intentos de envío fallidos desde el arranque (los eventos NO se descartan). */
    public long getFallosDeEnvio() {
        return fallosDeEnvio.get();
    }

    /** Eventos a la espera de ser publicados en Kafka. */
    public long pendientes() {
        return repository.count();
    }

    @PreDestroy
    void detener() {
        // Lo que no alcanzó a salir queda en la tabla y se publica en el próximo arranque.
        ejecutor.shutdownNow();
    }
}
