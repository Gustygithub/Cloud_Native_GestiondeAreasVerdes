package com.areasverdes.metricas.messaging.kafka;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.dto.ReporteKafkaEvent;
import com.areasverdes.metricas.service.MetricasService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consume {@code areasverdes.reportes.eventos} en el grupo {@code metricas-tiempo-real}. Varias
 * instancias de ms-metricas se reparten las 6 particiones; otros grupos (p. ej. areas-reportes-sync
 * de ms-areas) leen el mismo tópico de forma independiente. Listener delgado: valida y delega.
 */
@Component
@ConditionalOnProperty(prefix = "app.kafka", name = "habilitado", havingValue = "true", matchIfMissing = true)
public class ReporteEventosListener {

    private static final Logger log = LoggerFactory.getLogger(ReporteEventosListener.class);

    private final MetricasService metricasService;
    private final ValidadorEventos validador;

    public ReporteEventosListener(MetricasService metricasService, ValidadorEventos validador) {
        this.metricasService = metricasService;
        this.validador = validador;
    }

    @KafkaListener(id = "metricas-reportes",
            topics = KafkaTopicos.REPORTES_EVENTOS,
            groupId = KafkaTopicos.GRUPO_METRICAS,
            concurrency = "${app.kafka.consumidor.concurrencia:3}",
            containerFactory = "reportesKafkaListenerContainerFactory")
    public void alRecibir(ConsumerRecord<String, ReporteKafkaEvent> registro) {
        try (ContextoMdc mdc = ContextoMdc.de(registro)) {
            ReporteKafkaEvent evento = validador.validar(registro.value());
            mdc.conEventId(evento.eventId());
            boolean procesado = metricasService.procesarReporte(evento, registro.topic());
            log.debug("[KAFKA] Reporte {} tipo={} área={} estado={} procesado={}",
                    evento.reporteId(), evento.tipo(), evento.areaVerdeId(), evento.estadoNuevo(), procesado);
        }
    }
}
