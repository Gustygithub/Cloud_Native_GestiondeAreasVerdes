package com.areasverdes.metricas.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Copia local (contrato compartido) del evento del tópico {@code areasverdes.mantenimientos.eventos}.
 * La publica ms-areas (y el simulador de este servicio) con key = areaVerdeId. El tipo y la versión
 * de esquema se validan: un valor fuera del contrato va al DLT (error de payload, no reintentable).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record MantenimientoKafkaEvent(
        @NotBlank String eventId,
        @NotNull @Pattern(regexp = "MANTENIMIENTO_PROGRAMADO|MANTENIMIENTO_INICIADO|MANTENIMIENTO_COMPLETADO",
                message = "debe ser MANTENIMIENTO_PROGRAMADO, MANTENIMIENTO_INICIADO o MANTENIMIENTO_COMPLETADO") String tipo,
        @NotNull Instant occurredAt,
        @Min(value = SCHEMA_VERSION, message = "versión de esquema no soportada")
        @Max(value = SCHEMA_VERSION, message = "versión de esquema no soportada") int schemaVersion,
        String origen,
        @NotNull Long mantenimientoId,
        @NotNull Long areaVerdeId,
        String areaNombre,
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd") LocalDate fechaProgramada,
        String responsable,
        List<Long> reporteIds) {

    public static final int SCHEMA_VERSION = 1;
    public static final String MANTENIMIENTO_PROGRAMADO = "MANTENIMIENTO_PROGRAMADO";
    public static final String MANTENIMIENTO_INICIADO = "MANTENIMIENTO_INICIADO";
    public static final String MANTENIMIENTO_COMPLETADO = "MANTENIMIENTO_COMPLETADO";

    public MantenimientoKafkaEvent {
        reporteIds = reporteIds == null ? List.of() : List.copyOf(reporteIds);
    }
}
