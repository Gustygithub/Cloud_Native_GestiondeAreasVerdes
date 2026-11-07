package com.areasverdes.metricas.messaging.kafka;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.dto.MantenimientoKafkaEvent;
import com.areasverdes.metricas.service.MetricasService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consume {@code areasverdes.mantenimientos.eventos} en el grupo {@code metricas-tiempo-real}
 * (el grupo reportes-auditoria de ms-reportes lee el mismo tópico por su cuenta). Valida y delega.
 */
@Component
@ConditionalOnProperty(prefix = "app.kafka", name = "habilitado", havingValue = "true", matchIfMissing = true)
public class MantenimientoEventosListener {

    private static final Logger log = LoggerFactory.getLogger(MantenimientoEventosListener.class);

    private final MetricasService metricasService;
    private final ValidadorEventos validador;

    public MantenimientoEventosListener(MetricasService metricasService, ValidadorEventos validador) {
        this.metricasService = metricasService;
        this.validador = validador;
    }

    @KafkaListener(id = "metricas-mantenimientos",
            topics = KafkaTopicos.MANTENIMIENTOS_EVENTOS,
            groupId = KafkaTopicos.GRUPO_METRICAS,
            concurrency = "${app.kafka.consumidor.concurrencia:3}",
            containerFactory = "mantenimientosKafkaListenerContainerFactory")
    public void alRecibir(ConsumerRecord<String, MantenimientoKafkaEvent> registro) {
        try (ContextoMdc mdc = ContextoMdc.de(registro)) {
            MantenimientoKafkaEvent evento = validador.validar(registro.value());
            mdc.conEventId(evento.eventId());
            boolean procesado = metricasService.procesarMantenimiento(evento, registro.topic());
            log.debug("[KAFKA] Mantenimiento {} tipo={} área={} procesado={}",
                    evento.mantenimientoId(), evento.tipo(), evento.areaVerdeId(), procesado);
        }
    }
}
