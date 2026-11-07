package com.areasverdes.metricas.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;

/**
 * Copia local (contrato compartido) del evento del tópico {@code areasverdes.reportes.eventos}.
 * La publica ms-reportes (y el simulador de este servicio) con key = areaVerdeId.
 * Se toleran campos desconocidos para que el productor pueda evolucionar el esquema, pero los valores
 * enumerados del contrato (tipo, estados, categoría) y la versión de esquema se validan: un valor fuera
 * del contrato es un error de payload (no reintentable) y el mensaje va al DLT en vez de contaminar las métricas.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReporteKafkaEvent(
        @NotBlank String eventId,
        @NotNull @Pattern(regexp = "REPORTE_CREADO|REPORTE_ESTADO_CAMBIADO",
                message = "debe ser REPORTE_CREADO o REPORTE_ESTADO_CAMBIADO") String tipo,
        @NotNull Instant occurredAt,
        @Min(value = SCHEMA_VERSION, message = "versión de esquema no soportada")
        @Max(value = SCHEMA_VERSION, message = "versión de esquema no soportada") int schemaVersion,
        String origen,
        @NotNull Long reporteId,
        @NotNull Long areaVerdeId,
        String areaNombre,
        @Pattern(regexp = CATEGORIAS, message = "debe ser BASURA, PODA, ILUMINACION, JUEGOS_DANADOS u OTRO") String categoria,
        @Pattern(regexp = ESTADOS, message = "debe ser PENDIENTE, EN_REVISION, EN_MANTENIMIENTO o RESUELTO") String estadoAnterior,
        @NotBlank @Pattern(regexp = ESTADOS,
                message = "debe ser PENDIENTE, EN_REVISION, EN_MANTENIMIENTO o RESUELTO") String estadoNuevo) {

    public static final int SCHEMA_VERSION = 1;
    /** Estados del reporte según el contrato (null se acepta en estadoAnterior: REPORTE_CREADO no tiene). */
    public static final String ESTADOS = "PENDIENTE|EN_REVISION|EN_MANTENIMIENTO|RESUELTO";
    /** Categorías del reporte según el contrato (null se acepta y se cuenta como OTRO). */
    public static final String CATEGORIAS = "BASURA|PODA|ILUMINACION|JUEGOS_DANADOS|OTRO";

    public static final String REPORTE_CREADO = "REPORTE_CREADO";
    public static final String REPORTE_ESTADO_CAMBIADO = "REPORTE_ESTADO_CAMBIADO";
}
