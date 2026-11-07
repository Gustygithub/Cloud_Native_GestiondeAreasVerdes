package com.areasverdes.areas.messaging.kafka;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.Set;
import java.util.stream.Collectors;

/**
 * Productor del stream "areasverdes.mantenimientos.eventos" con su propio Transactional Outbox.
 *
 * MantenimientoService publica un ApplicationEvent dentro de su transacción; este componente lo
 * valida y lo guarda en kafka_outbox_evento en esa MISMA transacción:
 * <ul>
 *   <li>Rollback → la fila desaparece: nunca se publica un mantenimiento que no se confirmó.</li>
 *   <li>Commit → se pide a KafkaOutboxRelay una pasada en SU hilo (no el HTTP), que publica con
 *       key = areaVerdeId (misma partición y orden por área) y borra la fila al recibir el ack.
 *       Si Kafka está caído, el evento se reintenta hasta publicarse (no se pierde).</li>
 * </ul>
 * Kafka no rompe la respuesta HTTP ni el outbox de RabbitMQ (canal de comandos hacia ms-reportes).
 */
@Component
public class MantenimientoKafkaProducer {

    private static final Logger log = LoggerFactory.getLogger(MantenimientoKafkaProducer.class);

    private final KafkaOutboxEventoRepository repository;
    private final KafkaOutboxRelay relay;
    private final ObjectMapper objectMapper;
    private final Validator validator;
    private final boolean habilitado;

    public MantenimientoKafkaProducer(KafkaOutboxEventoRepository repository,
                                      KafkaOutboxRelay relay,
                                      ObjectMapper objectMapper,
                                      Validator validator,
                                      @Value("${app.kafka.habilitado:true}") boolean habilitado) {
        this.repository = repository;
        this.relay = relay;
        this.objectMapper = objectMapper;
        this.validator = validator;
        this.habilitado = habilitado;
    }

    /**
     * Se ejecuta de forma síncrona en la transacción del que publica. Sin transacción activa, el
     * save usa la suya propia y el envío se pide de inmediato.
     */
    @EventListener
    public void alPublicarse(MantenimientoKafkaEvent evento) {
        if (encolar(evento)) {
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        relay.solicitarEnvio();
                    }
                });
            } else {
                relay.solicitarEnvio();
            }
        }
    }

    /** Valida y guarda el evento en el outbox de Kafka. Devuelve false si se omitió. */
    boolean encolar(MantenimientoKafkaEvent evento) {
        if (!habilitado) {
            log.info("[KAFKA] Deshabilitado (app.kafka.habilitado=false): se omite {} del mantenimiento #{}",
                    evento.tipo(), evento.mantenimientoId());
            return false;
        }
        Set<ConstraintViolation<MantenimientoKafkaEvent>> violaciones = validator.validate(evento);
        if (!violaciones.isEmpty()) {
            // No se lanza: un evento de auditoría mal armado no debe revertir la operación de negocio.
            log.error("[KAFKA] Evento de mantenimiento inválido, NO se publica (mantenimiento #{}): {}",
                    evento.mantenimientoId(), violaciones.stream()
                            .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                            .sorted().collect(Collectors.joining(", ")));
            return false;
        }
        String payload;
        try {
            payload = objectMapper.writeValueAsString(evento);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo serializar el evento Kafka " + evento.eventId(), e);
        }
        repository.save(new KafkaOutboxEvento(KafkaTopics.MANTENIMIENTOS_EVENTOS,
                String.valueOf(evento.areaVerdeId()), evento.eventId(), evento.tipo(), payload));
        log.debug("[KAFKA OUTBOX] {} del mantenimiento #{} encolado (eventId {})",
                evento.tipo(), evento.mantenimientoId(), evento.eventId());
        return true;
    }
}
