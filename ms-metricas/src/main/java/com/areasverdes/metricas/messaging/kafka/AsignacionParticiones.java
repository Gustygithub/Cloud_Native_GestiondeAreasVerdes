package com.areasverdes.metricas.messaging.kafka;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.service.MetricasService;
import com.areasverdes.metricas.service.ParteMetricas;
import com.areasverdes.metricas.service.PropiedadAreas;
import jakarta.annotation.PostConstruct;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.utils.Utils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Lleva qué particiones de los tópicos de eventos tiene asignadas ESTA instancia en el grupo
 * metricas-tiempo-real (lo informa el rebalanceo de cada consumidor) y, con eso, de qué parte de qué área
 * es dueña. La partición de un área se calcula igual que el particionador por defecto del productor
 * (murmur2 de la key areaVerdeId módulo la cantidad de particiones del tópico).
 * <ul>
 *   <li>Al recibir particiones: espera a que la tabla de snapshots esté al día y siembra la parte de cada
 *       área de esas particiones con el último snapshot (lo dejó el dueño anterior al cederlas).</li>
 *   <li>Al ceder particiones (rebalanceo cooperativo o apagado): publica en el acto el snapshot de esas
 *       áreas y descarta la parte local, para no seguir publicando un estado viejo.</li>
 *   <li>Al perderlas (onPartitionsLost: otra instancia ya puede ser dueña): solo descarta, sin publicar.</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(prefix = "app.kafka", name = "habilitado", havingValue = "true", matchIfMissing = true)
public class AsignacionParticiones implements ConsumerRebalanceListener, PropiedadAreas {

    private static final Logger log = LoggerFactory.getLogger(AsignacionParticiones.class);
    static final Duration ESPERA_TABLA = Duration.ofSeconds(10);

    private final MetricasService metricasService;
    private final SnapshotMetricasPublisher publicador;
    private final TablaSnapshotsMetricas tabla;
    private final Set<TopicPartition> propias = ConcurrentHashMap.newKeySet();

    public AsignacionParticiones(MetricasService metricasService, SnapshotMetricasPublisher publicador,
                                 TablaSnapshotsMetricas tabla) {
        this.metricasService = metricasService;
        this.publicador = publicador;
        this.tabla = tabla;
    }

    @PostConstruct
    void instalar() {
        metricasService.usarPropiedadAreas(this);
    }

    /** Partición en la que el particionador por defecto de Kafka pone la key areaVerdeId. */
    public static int particionDe(Long areaVerdeId, int particiones) {
        byte[] key = String.valueOf(areaVerdeId).getBytes(StandardCharsets.UTF_8);
        return Utils.toPositive(Utils.murmur2(key)) % particiones;
    }

    @Override
    public boolean esDueno(ParteMetricas parte, Long areaVerdeId) {
        return propias.contains(new TopicPartition(parte.topico(), particionDe(areaVerdeId, parte.particiones())));
    }

    @Override
    public void onPartitionsAssigned(Collection<TopicPartition> particiones) {
        List<TopicPartition> deEventos = deEventos(particiones);
        if (deEventos.isEmpty()) {
            return;
        }
        if (!tabla.ponerseAlDia(ESPERA_TABLA)) {
            log.warn("[KAFKA] La tabla de snapshots no se puso al día en {} s: las partes se siembran con lo leído "
                    + "y se completan cuando lleguen los snapshots", ESPERA_TABLA.toSeconds());
        }
        for (TopicPartition tp : deEventos) {
            ParteMetricas parte = ParteMetricas.deTopico(tp.topic());
            // Se siembra ANTES de declararse dueño: el publicador no ve nunca una parte propia vacía.
            metricasService.asumirParte(parte, enParticion(parte, tp));
            propias.add(tp);
        }
        log.info("[KAFKA] Particiones asignadas a esta instancia: {} (partes sembradas desde {})",
                deEventos, KafkaTopicos.METRICAS_AREA);
    }

    @Override
    public void onPartitionsRevoked(Collection<TopicPartition> particiones) {
        List<TopicPartition> deEventos = deEventos(particiones);
        for (TopicPartition tp : deEventos) {
            ParteMetricas parte = ParteMetricas.deTopico(tp.topic());
            // Mientras sigue siendo dueña publica el último estado, para que el próximo dueño lo siembre.
            publicador.publicarAhora(metricasService.areasConParte(parte, enParticion(parte, tp)));
            propias.remove(tp);
            metricasService.cederParte(parte, enParticion(parte, tp));
        }
        if (!deEventos.isEmpty()) {
            log.info("[KAFKA] Particiones cedidas por esta instancia: {}", deEventos);
        }
    }

    @Override
    public void onPartitionsLost(Collection<TopicPartition> particiones) {
        List<TopicPartition> deEventos = deEventos(particiones);
        for (TopicPartition tp : deEventos) {
            ParteMetricas parte = ParteMetricas.deTopico(tp.topic());
            propias.remove(tp);
            metricasService.cederParte(parte, enParticion(parte, tp));
        }
        if (!deEventos.isEmpty()) {
            log.warn("[KAFKA] Particiones perdidas (sin publicar su estado): {}", deEventos);
        }
    }

    private static Predicate<Long> enParticion(ParteMetricas parte, TopicPartition tp) {
        return area -> particionDe(area, parte.particiones()) == tp.partition();
    }

    private static List<TopicPartition> deEventos(Collection<TopicPartition> particiones) {
        return particiones.stream().filter(tp -> ParteMetricas.deTopico(tp.topic()) != null).toList();
    }
}
