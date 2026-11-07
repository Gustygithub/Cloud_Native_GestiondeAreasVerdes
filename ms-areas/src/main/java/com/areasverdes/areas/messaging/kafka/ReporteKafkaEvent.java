package com.areasverdes.areas.messaging.kafka;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.time.Instant;

/**
 * Evento del tópico "areasverdes.reportes.eventos" (lo producen ms-reportes y el simulador).
 * Copia LOCAL del contrato JSON: no se comparten clases entre servicios. Tolera campos
 * desconocidos para que el productor pueda evolucionar el esquema sin romper a ms-areas.
 *
 * Los valores enumerados (tipo, categoría, estados) y la versión de esquema se validan contra el
 * contrato: un evento fuera de contrato lanza ConstraintViolationException (no reintentable) y va
 * al DLT en vez de registrarse como procesado sin efecto. @Pattern acepta null, así que
 * estadoAnterior y categoria siguen siendo opcionales.
 *
 * @param tipo REPORTE_CREADO o REPORTE_ESTADO_CAMBIADO
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReporteKafkaEvent(
        @NotBlank String eventId,
        @NotNull @Pattern(regexp = TIPOS, message = "tipo fuera de contrato") String tipo,
        @NotNull Instant occurredAt,
        @Min(value = SCHEMA_VERSION, message = "versión de esquema no soportada")
        @Max(value = SCHEMA_VERSION, message = "versión de esquema no soportada") int schemaVersion,
        String origen,
        @NotNull Long reporteId,
        @NotNull Long areaVerdeId,
        String areaNombre,
        @Pattern(regexp = CATEGORIAS, message = "categoría fuera de contrato") String categoria,
        @Pattern(regexp = ESTADOS, message = "estado fuera de contrato") String estadoAnterior,
        @NotBlank @Pattern(regexp = ESTADOS, message = "estado fuera de contrato") String estadoNuevo) {

    /** Única versión de esquema que entiende ms-areas. */
    public static final int SCHEMA_VERSION = 1;
    static final String TIPOS = "REPORTE_CREADO|REPORTE_ESTADO_CAMBIADO";
    static final String CATEGORIAS = "BASURA|PODA|ILUMINACION|JUEGOS_DANADOS|OTRO";
    static final String ESTADOS = "PENDIENTE|EN_REVISION|EN_MANTENIMIENTO|RESUELTO";


    public static final String REPORTE_CREADO = "REPORTE_CREADO";
    public static final String REPORTE_ESTADO_CAMBIADO = "REPORTE_ESTADO_CAMBIADO";
    public static final String ESTADO_RESUELTO = "RESUELTO";
}
