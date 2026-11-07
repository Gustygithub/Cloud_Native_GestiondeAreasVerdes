package com.areasverdes.metricas.messaging.kafka;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.dto.MetricasAreaSnapshot;
import com.areasverdes.metricas.service.MetricasService;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.WakeupException;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.SmartLifecycle;
import org.springframework.kafka.listener.AbstractMessageListenerContainer;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;

/**
 * Lector del tópico compactado {@code areasverdes.metricas.area} (como una "tabla": último snapshot por área).
 * No usa consumer group: se asigna TODAS las particiones, lee desde el principio y no confirma offsets,
 * porque cada instancia necesita la tabla completa.
 * <ul>
 *   <li>Al arrancar, {@link #start()} espera a leer hasta el final del tópico (con un tope de tiempo) ANTES de
 *       que arranquen los listeners de eventos (fase de lifecycle menor): así la parte de cada área se siembra
 *       con el último estado y un reinicio no publica métricas truncadas.</li>
 *   <li>Después sigue leyendo en segundo plano: los snapshots que publican otras instancias completan la parte
 *       de la que esta instancia no es dueña.</li>
 *   <li>{@link #ponerseAlDia(Duration)} espera a haber leído hasta el final actual (se usa al recibir una
 *       partición, para sembrar con el snapshot que el dueño anterior publicó al cederla).</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(prefix = "app.kafka", name = "habilitado", havingValue = "true", matchIfMissing = true)
public class TablaSnapshotsMetricas implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(TablaSnapshotsMetricas.class);

    /** Arranca antes (y se detiene después) que los contenedores de listeners de Kafka. */
    static final int FASE = AbstractMessageListenerContainer.DEFAULT_PHASE - 100;
    private static final Duration POLL = Duration.ofMillis(200);

    private final KafkaProperties kafkaProperties;
    private final MetricasService metricasService;
    private final ObjectMapper objectMapper;
    private final Duration esperaCargaInicial;

    private final CompletableFuture<Void> cargaInicial = new CompletableFuture<>();
    private final Queue<Sincronizacion> sincronizaciones = new ConcurrentLinkedQueue<>();
    private volatile boolean activo;
    private volatile Consumer<String, String> consumidor;
    private Thread hilo;

    /** Pedido de "ponerse al día": se completa cuando la posición alcanza los end offsets pedidos. */
    private static final class Sincronizacion {
        final CompletableFuture<Void> listo = new CompletableFuture<>();
        Map<TopicPartition, Long> hasta;
    }

    public TablaSnapshotsMetricas(KafkaProperties kafkaProperties, MetricasService metricasService,
                                  ObjectMapper objectMapper,
                                  @Value("${app.kafka.snapshot.espera-carga-inicial-ms:15000}") long esperaCargaInicialMs) {
        this.kafkaProperties = kafkaProperties;
        this.metricasService = metricasService;
        this.objectMapper = objectMapper.copy()
                .registerModule(new JavaTimeModule())
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
        this.esperaCargaInicial = Duration.ofMillis(esperaCargaInicialMs);
    }

    @Override
    public int getPhase() {
        return FASE;
    }

    @Override
    public synchronized void start() {
        if (activo) {
            return;
        }
        activo = true;
        hilo = new Thread(this::ejecutar, "tabla-snapshots-metricas");
        hilo.setDaemon(true);
        hilo.start();
        try {
            cargaInicial.get(esperaCargaInicial.toMillis(), TimeUnit.MILLISECONDS);
            log.info("[KAFKA] Tabla de snapshots cargada desde {} antes de iniciar los listeners", KafkaTopicos.METRICAS_AREA);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ex) {
            log.warn("[KAFKA] No se terminó de leer {} en {} ms; los listeners arrancan igual y las partes se siembran "
                    + "a medida que lleguen los snapshots", KafkaTopicos.METRICAS_AREA, esperaCargaInicial.toMillis());
        }
    }

    @Override
    public synchronized void stop() {
        activo = false;
        Consumer<String, String> actual = consumidor;
        if (actual != null) {
            actual.wakeup();
        }
        if (hilo != null) {
            try {
                hilo.join(5_000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
        }
        sincronizaciones.forEach(s -> s.listo.complete(null));
        sincronizaciones.clear();
    }

    @Override
    public boolean isRunning() {
        return activo;
    }

    /**
     * Espera a que la tabla haya leído todo lo publicado hasta este momento.
     *
     * @return true si se puso al día dentro del plazo
     */
    public boolean ponerseAlDia(Duration plazo) {
        if (!activo) {
            return false;
        }
        Sincronizacion sincronizacion = new Sincronizacion();
        sincronizaciones.add(sincronizacion);
        try {
            sincronizacion.listo.get(plazo.toMillis(), TimeUnit.MILLISECONDS);
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return false;
        } catch (Exception ex) {
            return false;
        } finally {
            sincronizaciones.remove(sincronizacion);
        }
    }

    private void ejecutar() {
        Map<TopicPartition, Long> finCargaInicial = null;
        List<TopicPartition> particiones = null;
        while (activo) {
            try {
                if (consumidor == null) {
                    consumidor = crearConsumidor();
                }
                if (particiones == null) {
                    List<PartitionInfo> info = consumidor.partitionsFor(KafkaTopicos.METRICAS_AREA, Duration.ofSeconds(5));
                    if (info == null || info.isEmpty()) {
                        // El tópico aún no existe (lo crea KafkaAdmin): no hay nada que cargar todavía.
                        cargaInicial.complete(null);
                        dormir(1_000);
                        continue;
                    }
                    particiones = info.stream().map(p -> new TopicPartition(p.topic(), p.partition())).toList();
                    consumidor.assign(particiones);
                    consumidor.seekToBeginning(particiones);
                    finCargaInicial = consumidor.endOffsets(particiones);
                }
                for (ConsumerRecord<String, String> registro : consumidor.poll(POLL)) {
                    aplicar(registro);
                }
                if (!cargaInicial.isDone() && alcanzado(finCargaInicial)) {
                    cargaInicial.complete(null);
                }
                atenderSincronizaciones(particiones);
            } catch (WakeupException ex) {
                break;
            } catch (Exception ex) {
                log.warn("[KAFKA] Error leyendo {}: {} (se reintenta)", KafkaTopicos.METRICAS_AREA, ex.getMessage());
                dormir(1_000);
            }
        }
        Consumer<String, String> actual = consumidor;
        consumidor = null;
        if (actual != null) {
            try {
                actual.close(Duration.ofSeconds(2));
            } catch (Exception ex) {
                log.debug("[KAFKA] Error al cerrar el lector de snapshots: {}", ex.getMessage());
            }
        }
    }

    private void atenderSincronizaciones(List<TopicPartition> particiones) {
        for (Sincronizacion sincronizacion : sincronizaciones) {
            if (sincronizacion.hasta == null) {
                sincronizacion.hasta = consumidor.endOffsets(particiones);
            }
            if (alcanzado(sincronizacion.hasta)) {
                sincronizacion.listo.complete(null);
            }
        }
    }

    private boolean alcanzado(Map<TopicPartition, Long> fin) {
        if (fin == null) {
            return false;
        }
        for (Map.Entry<TopicPartition, Long> entrada : fin.entrySet()) {
            if (consumidor.position(entrada.getKey()) < entrada.getValue()) {
                return false;
            }
        }
        return true;
    }

    private void aplicar(ConsumerRecord<String, String> registro) {
        try (ContextoMdc ignored = ContextoMdc.de(registro)) {
            if (registro.value() == null) {
                if (registro.key() != null) {
                    metricasService.olvidarSnapshot(Long.valueOf(registro.key()));
                }
                return;
            }
            metricasService.registrarSnapshotPublicado(objectMapper.readValue(registro.value(), MetricasAreaSnapshot.class));
        } catch (Exception ex) {
            log.warn("[KAFKA] Snapshot ilegible en {} (key={}): {}", KafkaTopicos.METRICAS_AREA, registro.key(), ex.getMessage());
        }
    }

    private Consumer<String, String> crearConsumidor() {
        Map<String, Object> config = kafkaProperties.buildConsumerProperties(null);
        // Sin grupo: lectura completa del tópico en cada instancia, sin confirmar offsets.
        config.remove(ConsumerConfig.GROUP_ID_CONFIG);
        config.remove(ConsumerConfig.PARTITION_ASSIGNMENT_STRATEGY_CONFIG);
        config.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        config.put(ConsumerConfig.ALLOW_AUTO_CREATE_TOPICS_CONFIG, false);
        config.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        config.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, 500);
        Object clientId = config.get(ConsumerConfig.CLIENT_ID_CONFIG);
        config.put(ConsumerConfig.CLIENT_ID_CONFIG, (clientId == null ? "ms-metricas" : clientId) + "-tabla-snapshots");
        return new KafkaConsumer<>(config, new StringDeserializer(), new StringDeserializer());
    }

    private static void dormir(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }
}
