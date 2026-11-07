package com.areasverdes.areas.messaging.kafka;

import com.areasverdes.areas.entity.AreaVerde;
import com.areasverdes.areas.entity.Mantenimiento;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Evento que ms-areas publica en "areasverdes.mantenimientos.eventos" (key = areaVerdeId).
 * Es distinto de MantenimientoEvent (RabbitMQ): este es el stream de auditoría/analítica y
 * sigue el contrato compartido de Kafka. Viaja como JSON sin headers de tipo.
 * Lleva las restricciones del contrato: MantenimientoKafkaProducer lo valida antes de encolarlo
 * y no publica uno inválido (así el error no aparece recién en los consumidores).
 *
 * @param tipo MANTENIMIENTO_PROGRAMADO, MANTENIMIENTO_INICIADO o MANTENIMIENTO_COMPLETADO
 */
public record MantenimientoKafkaEvent(
        @NotBlank String eventId,
        @NotNull @Pattern(regexp = "MANTENIMIENTO_PROGRAMADO|MANTENIMIENTO_INICIADO|MANTENIMIENTO_COMPLETADO") String tipo,
        @NotNull Instant occurredAt,
        int schemaVersion,
        String origen,
        @NotNull Long mantenimientoId,
        @NotNull Long areaVerdeId,
        String areaNombre,
        LocalDate fechaProgramada,
        String responsable,
        @NotNull List<Long> reporteIds) {

    public static final String MANTENIMIENTO_PROGRAMADO = "MANTENIMIENTO_PROGRAMADO";
    public static final String MANTENIMIENTO_INICIADO = "MANTENIMIENTO_INICIADO";
    public static final String MANTENIMIENTO_COMPLETADO = "MANTENIMIENTO_COMPLETADO";
    public static final int SCHEMA_VERSION = 1;

    /** Arma el evento a partir del mantenimiento ya guardado (con id asignado). */
    public static MantenimientoKafkaEvent de(String tipo, Mantenimiento mantenimiento) {
        AreaVerde area = mantenimiento.getAreaVerde();
        List<Long> reportes = mantenimiento.getReporteIds() == null ? List.of() : List.copyOf(mantenimiento.getReporteIds());
        return new MantenimientoKafkaEvent(
                UUID.randomUUID().toString(), tipo, Instant.now(), SCHEMA_VERSION, KafkaTopics.ORIGEN,
                mantenimiento.getId(), area.getId(), area.getNombre(),
                mantenimiento.getFechaProgramada(), mantenimiento.getResponsable(), reportes);
    }
}
