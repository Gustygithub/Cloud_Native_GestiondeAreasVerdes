package com.areasverdes.reportes.auditoria;

import com.areasverdes.reportes.messaging.kafka.MantenimientoKafkaEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Auditoría de los eventos de mantenimiento que llegan por Kafka. Idempotente por eventId:
 * Kafka entrega al menos una vez (un rebalanceo o un reintento pueden repetir un registro), así
 * que un evento ya registrado se ignora. Además de la consulta previa, la restricción UNIQUE
 * cubre la carrera entre dos consumidores que procesan el mismo evento a la vez.
 */
@Service
public class AuditoriaMantenimientoService {

    private static final Logger log = LoggerFactory.getLogger(AuditoriaMantenimientoService.class);

    private final AuditoriaMantenimientoRepository repository;
    private final Clock clock;

    @Autowired
    public AuditoriaMantenimientoService(AuditoriaMantenimientoRepository repository) {
        this(repository, Clock.systemUTC());
    }

    AuditoriaMantenimientoService(AuditoriaMantenimientoRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /**
     * Registra el evento. Devuelve true si se guardó y false si era un duplicado.
     * No es @Transactional a propósito: saveAndFlush abre su propia transacción y así un
     * duplicado detectado por la UNIQUE no deja una transacción externa marcada para rollback.
     */
    public boolean registrar(MantenimientoKafkaEvent evento, int partition, long offset) {
        if (repository.existsByEventId(evento.eventId())) {
            log.info("[Kafka] Evento {} ya auditado: se ignora (reentrega)", evento.eventId());
            return false;
        }
        AuditoriaMantenimiento registro = new AuditoriaMantenimiento(
                evento.eventId(), evento.tipo(), evento.mantenimientoId(), evento.areaVerdeId(),
                unirIds(evento.reporteIds()), evento.occurredAt(), Instant.now(clock), partition, offset);
        try {
            repository.saveAndFlush(registro);
        } catch (DataIntegrityViolationException e) {
            // Solo es un duplicado si el eventId ya quedó guardado (carrera con otro consumidor).
            // Cualquier otra violación (largo, nulo, etc.) no se arregla reintentando: va al DLT.
            if (repository.existsByEventId(evento.eventId())) {
                log.info("[Kafka] Evento {} ya auditado por otro consumidor: se ignora", evento.eventId());
                return false;
            }
            throw new EventoNoAuditableException(
                    "El evento " + evento.eventId() + " viola una restricción de auditoria_mantenimiento", e);
        }
        log.info("[Kafka] Auditado {} mantenimiento #{} (eventId={})",
                evento.tipo(), evento.mantenimientoId(), evento.eventId());
        return true;
    }

    /** Los últimos N registros, del más reciente al más antiguo. */
    public List<AuditoriaMantenimiento> ultimos(int limite) {
        return repository.findAllByOrderByIdDesc(PageRequest.of(0, limite));
    }

    static String unirIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return "";
        }
        return ids.stream().filter(Objects::nonNull).map(String::valueOf).collect(Collectors.joining(","));
    }
}
