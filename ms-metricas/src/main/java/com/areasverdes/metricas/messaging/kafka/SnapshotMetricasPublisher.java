package com.areasverdes.metricas.messaging.kafka;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.config.MetricasKafkaProperties;
import com.areasverdes.metricas.dto.MetricasAreaSnapshot;
import com.areasverdes.metricas.service.MetricasActualizadasEvent;
import com.areasverdes.metricas.service.MetricasService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Publica el último snapshot de cada área en el tópico compactado {@code areasverdes.metricas.area}
 * (key = areaVerdeId). Con debounce: cada evento solo marca el área como "pendiente" y cada
 * {@code app.kafka.snapshot.intervalo-ms} (5 s por defecto) se publica UN snapshot por área cambiada,
 * aunque en ese intervalo hayan llegado cientos de eventos de esa área.
 * <p>
 * Con varias instancias del grupo metricas-tiempo-real, los reportes y los mantenimientos de un área pueden
 * estar en instancias distintas (el reparto de particiones de cada tópico es independiente). Para que el
 * valor compactado no alterne entre versiones parciales, cada instancia publica solo las áreas de las que es
 * dueña de alguna parte y completa la otra con el último snapshot del tópico ({@link MetricasService#snapshotDeArea}).
 * Al perder una partición en un rebalanceo se publica en el acto ({@link #publicarAhora}) para que el nuevo
 * dueño siembre su parte con el estado al día.
 */
@Component
public class SnapshotMetricasPublisher {

    private static final Logger log = LoggerFactory.getLogger(SnapshotMetricasPublisher.class);

    private final MetricasService metricasService;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final MetricasKafkaProperties propiedades;
    static final long ESPERA_PUBLICACION_SEGUNDOS = 10;

    private final Set<Long> areasPendientes = ConcurrentHashMap.newKeySet();

    public SnapshotMetricasPublisher(MetricasService metricasService, KafkaTemplate<String, Object> kafkaTemplate,
                                     MetricasKafkaProperties propiedades) {
        this.metricasService = metricasService;
        this.kafkaTemplate = kafkaTemplate;
        this.propiedades = propiedades;
    }

    @EventListener
    public void alActualizarMetricas(MetricasActualizadasEvent evento) {
        if (evento.areaVerdeId() != null) {
            areasPendientes.add(evento.areaVerdeId());
        }
    }

    @Scheduled(fixedDelayString = "${app.kafka.snapshot.intervalo-ms:5000}",
            initialDelayString = "${app.kafka.snapshot.intervalo-ms:5000}")
    public void publicarPendientes() {
        if (areasPendientes.isEmpty()) {
            return;
        }
        List<Long> areas = new ArrayList<>(areasPendientes);
        areasPendientes.removeAll(areas);
        if (!propiedades.estaHabilitado()) {
            log.info("[KAFKA] Kafka deshabilitado (app.kafka.habilitado=false): se omiten {} snapshot(s) de métricas", areas.size());
            return;
        }
        for (Long areaVerdeId : areas) {
            metricasService.snapshotDeArea(areaVerdeId).ifPresent(this::publicar);
        }
    }

    /**
     * Publica YA los snapshots de las áreas indicadas y espera la confirmación del broker (se usa antes de
     * ceder una partición). Un fallo se loguea y el área queda pendiente para el ciclo normal.
     */
    public void publicarAhora(Collection<Long> areas) {
        if (areas.isEmpty() || !propiedades.estaHabilitado()) {
            return;
        }
        for (Long areaVerdeId : areas) {
            metricasService.snapshotDeArea(areaVerdeId).ifPresent(snapshot -> {
                try {
                    kafkaTemplate.send(KafkaTopicos.METRICAS_AREA, String.valueOf(areaVerdeId), snapshot)
                            .get(ESPERA_PUBLICACION_SEGUNDOS, TimeUnit.SECONDS);
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    areasPendientes.add(areaVerdeId);
                } catch (Exception ex) {
                    areasPendientes.add(areaVerdeId);
                    log.warn("[KAFKA] No se pudo publicar el snapshot del área {} antes de ceder la partición: {}",
                            areaVerdeId, ex.getMessage());
                }
            });
        }
        log.info("[KAFKA] Publicados {} snapshot(s) antes de ceder particiones", areas.size());
    }

    private void publicar(MetricasAreaSnapshot snapshot) {
        String key = String.valueOf(snapshot.areaVerdeId());
        kafkaTemplate.send(KafkaTopicos.METRICAS_AREA, key, snapshot).whenComplete((resultado, error) -> {
            if (error != null) {
                // Se vuelve a marcar: el próximo ciclo reintenta con el snapshot más reciente.
                areasPendientes.add(snapshot.areaVerdeId());
                log.warn("[KAFKA] No se pudo publicar el snapshot del área {}: {}", key, error.getMessage());
            } else {
                log.debug("[KAFKA] Snapshot del área {} publicado en {} partición={} offset={}", key,
                        KafkaTopicos.METRICAS_AREA, resultado.getRecordMetadata().partition(),
                        resultado.getRecordMetadata().offset());
            }
        });
    }
}
