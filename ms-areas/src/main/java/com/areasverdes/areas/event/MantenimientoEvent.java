package com.areasverdes.areas.event;

import com.areasverdes.areas.config.RabbitNames;
import com.areasverdes.areas.entity.EstadoMantenimiento;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;
import java.util.List;

/**
 * Evento que ms-areas publica en RabbitMQ al programar o completar un mantenimiento.
 * Viaja como JSON; ms-reportes tiene su propio record equivalente (no se comparten clases).
 *
 * @param estado nombre del {@link EstadoMantenimiento} (PROGRAMADO o COMPLETADO).
 */
public record MantenimientoEvent(
        Long mantenimientoId,
        Long areaVerdeId,
        List<Long> reporteIds,
        String estado,
        Instant ocurridoEn) {

    public static MantenimientoEvent de(Long mantenimientoId, Long areaVerdeId,
                                        List<Long> reporteIds, EstadoMantenimiento estado) {
        return new MantenimientoEvent(mantenimientoId, areaVerdeId,
                reporteIds == null ? List.of() : List.copyOf(reporteIds),
                estado.name(), Instant.now());
    }

    /** Routing key del exchange según el estado. No se serializa (no es parte del mensaje). */
    @JsonIgnore
    public String routingKey() {
        return switch (EstadoMantenimiento.valueOf(estado)) {
            case PROGRAMADO -> RabbitNames.RK_MANTENIMIENTO_PROGRAMADO;
            case COMPLETADO -> RabbitNames.RK_MANTENIMIENTO_COMPLETADO;
            default -> throw new IllegalStateException("No se publican eventos para el estado " + estado);
        };
    }
}
