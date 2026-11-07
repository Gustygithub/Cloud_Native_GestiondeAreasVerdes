package com.areasverdes.areas.messaging.kafka;

import com.areasverdes.areas.service.EstadisticaAreaService;
import com.areasverdes.areas.service.EstadisticaAreaService.Resultado;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * Consumidor de "areasverdes.reportes.eventos" con el grupo areas-reportes-sync. Es delgado:
 * valida y delega en EstadisticaAreaService (analítica histórica por área).
 *
 * NO toca los "reportesPendientes" del área: esos los sigue manteniendo el suscriptor RabbitMQ
 * (ReporteEventListener). Kafka y RabbitMQ son flujos independientes.
 *
 * Errores: un evento inválido lanza ConstraintViolationException (no reintentable) y el
 * DefaultErrorHandler lo envía directo al DLT; un error transitorio se reintenta con backoff.
 */
@Component
@ConditionalOnProperty(name = "app.kafka.habilitado", havingValue = "true", matchIfMissing = true)
public class ReporteKafkaListener {

    private static final Logger log = LoggerFactory.getLogger(ReporteKafkaListener.class);

    private final EstadisticaAreaService estadisticaAreaService;
    private final Validator validator;

    public ReporteKafkaListener(EstadisticaAreaService estadisticaAreaService, Validator validator) {
        this.estadisticaAreaService = estadisticaAreaService;
        this.validator = validator;
    }

    @KafkaListener(id = "areas-reportes-sync-listener",
            topics = KafkaTopics.REPORTES_EVENTOS,
            groupId = KafkaTopics.GRUPO_REPORTES_SYNC)
    public void alRecibir(ConsumerRecord<String, ReporteKafkaEvent> registro) {
        ReporteKafkaEvent evento = registro.value();
        MDC.put("kafkaTopic", registro.topic());
        MDC.put("kafkaParticion", String.valueOf(registro.partition()));
        MDC.put("kafkaOffset", String.valueOf(registro.offset()));
        try {
            validar(evento);
            MDC.put("eventId", evento.eventId());
            MDC.put("areaVerdeId", String.valueOf(evento.areaVerdeId()));

            Resultado resultado = estadisticaAreaService.procesar(evento);
            switch (resultado) {
                case APLICADO -> log.info("[KAFKA] {} p{}@{}: {} del reporte #{} aplicado a la estadística del área #{}",
                        registro.topic(), registro.partition(), registro.offset(),
                        evento.tipo(), evento.reporteId(), evento.areaVerdeId());
                case DUPLICADO -> log.info("[KAFKA] Evento duplicado ignorado (eventId {})", evento.eventId());
                case AREA_INEXISTENTE -> log.warn("[KAFKA] El área #{} no existe en ms-areas (origen {}): "
                        + "se confirma el evento {} sin estadística ni registro de idempotencia", evento.areaVerdeId(), evento.origen(), evento.eventId());
                case SIN_CAMBIOS -> log.debug("[KAFKA] Evento {} sin efecto en la estadística", evento.eventId());
                case IGNORADO_SIMULADOR -> log.debug("[KAFKA] Evento {} del simulador (área #{}) ignorado: "
                        + "se confirma sin estadística ni registro de idempotencia", evento.eventId(), evento.areaVerdeId());
            }
        } finally {
            MDC.remove("kafkaTopic");
            MDC.remove("kafkaParticion");
            MDC.remove("kafkaOffset");
            MDC.remove("eventId");
            MDC.remove("areaVerdeId");
        }
    }

    private void validar(ReporteKafkaEvent evento) {
        if (evento == null) {
            throw new IllegalArgumentException("Evento de reporte vacío (payload nulo)");
        }
        Set<ConstraintViolation<ReporteKafkaEvent>> violaciones = validator.validate(evento);
        if (!violaciones.isEmpty()) {
            String detalle = violaciones.stream()
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .sorted()
                    .collect(Collectors.joining(", "));
            throw new ConstraintViolationException("Evento de reporte inválido: " + detalle, violaciones);
        }
    }
}
