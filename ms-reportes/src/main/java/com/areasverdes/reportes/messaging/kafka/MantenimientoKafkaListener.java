package com.areasverdes.reportes.messaging.kafka;

import com.areasverdes.reportes.auditoria.AuditoriaMantenimientoService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * Consumidor de {@value KafkaTopics#MANTENIMIENTOS_EVENTOS} con el group
 * {@value KafkaTopics#GRUPO_AUDITORIA}. Es delgado: valida el payload y delega en
 * AuditoriaMantenimientoService. Payload inválido → excepción NO reintentable → DLT.
 *
 * Los eventos del simulador de ms-metricas (origen = "simulador") comparten el tópico pero no son
 * mantenimientos reales: se descartan sin persistir y sin DLT; el listener retorna normalmente, así
 * que el offset se confirma igual que con un evento procesado.
 *
 * No toca el estado de los reportes: eso lo sigue haciendo el consumidor RabbitMQ
 * (MantenimientoEventListener). Aquí solo se lleva un registro de auditoría independiente.
 */
@Component
@ConditionalOnProperty(prefix = "app.kafka", name = "habilitado", havingValue = "true", matchIfMissing = true)
public class MantenimientoKafkaListener {

    private static final Logger log = LoggerFactory.getLogger(MantenimientoKafkaListener.class);

    private final AuditoriaMantenimientoService auditoriaService;
    private final Validator validator;

    public MantenimientoKafkaListener(AuditoriaMantenimientoService auditoriaService, Validator validator) {
        this.auditoriaService = auditoriaService;
        this.validator = validator;
    }

    @KafkaListener(id = "reportes-auditoria-mantenimientos",
            topics = KafkaTopics.MANTENIMIENTOS_EVENTOS,
            groupId = KafkaTopics.GRUPO_AUDITORIA)
    public void recibir(ConsumerRecord<String, MantenimientoKafkaEvent> record) {
        MantenimientoKafkaEvent evento = record.value();
        try (KafkaMdc ignored = KafkaMdc.de(record, evento != null ? evento.eventId() : null)) {
            if (evento == null) {
                throw new IllegalArgumentException("Payload nulo en " + record.topic() + "-" + record.partition()
                        + "@" + record.offset());
            }
            if (evento.esSimulado()) {
                log.info("[Kafka] {} ignora evento simulado eventId={} ({} área {}, partición {} offset {})",
                        KafkaTopics.GRUPO_AUDITORIA, evento.eventId(), evento.tipo(), evento.areaVerdeId(),
                        record.partition(), record.offset());
                return;
            }
            Set<ConstraintViolation<MantenimientoKafkaEvent>> violaciones = validator.validate(evento);
            if (!violaciones.isEmpty()) {
                throw new ConstraintViolationException("Evento de mantenimiento inválido: " + describir(violaciones),
                        violaciones);
            }
            log.info("[Kafka] {} recibió {} mantenimiento #{} área {} (partición {} offset {})",
                    KafkaTopics.GRUPO_AUDITORIA, evento.tipo(), evento.mantenimientoId(), evento.areaVerdeId(),
                    record.partition(), record.offset());
            auditoriaService.registrar(evento, record.partition(), record.offset());
        }
    }

    private static String describir(Set<? extends ConstraintViolation<?>> violaciones) {
        return violaciones.stream()
                .map(v -> v.getPropertyPath() + " " + v.getMessage())
                .sorted()
                .collect(Collectors.joining(", "));
    }
}
