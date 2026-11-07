package com.areasverdes.reportes.messaging.kafka;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Copia local del contrato de {@value KafkaTopics#MANTENIMIENTOS_EVENTOS} (lo publica ms-areas).
 * Se deserializa SIN headers de tipo (spring.json.value.default.type apunta a este record) y
 * tolerando campos desconocidos. Se valida con jakarta.validation antes de procesar: si es
 * inválido, la excepción no es reintentable y el mensaje va al DLT.
 *
 * Las restricciones cierran el contrato (tipo como enumeración, schemaVersion soportada) y respetan
 * los largos de la tabla auditoria_mantenimiento (event_id 64, tipo 40, reporte_ids 2000: 100 IDs
 * de hasta 19 dígitos más la coma), para que nada fuera de contrato llegue a la base de datos.
 *
 * @param tipo MANTENIMIENTO_PROGRAMADO, MANTENIMIENTO_INICIADO o MANTENIMIENTO_COMPLETADO
 * @param origen servicio que publicó el evento; {@value #ORIGEN_SIMULADOR} identifica los eventos
 *               sintéticos del simulador de ms-metricas (áreas 9001 a 9005), que no se auditan
 */
public record MantenimientoKafkaEvent(
        @NotBlank @Size(max = 64) String eventId,
        @NotNull @Pattern(regexp = TIPOS_VALIDOS, message = "debe ser " + TIPOS_VALIDOS) String tipo,
        @NotNull Instant occurredAt,
        @Min(value = SCHEMA_VERSION, message = "versión de esquema no soportada")
        @Max(value = SCHEMA_VERSION, message = "versión de esquema no soportada") int schemaVersion,
        String origen,
        @NotNull Long mantenimientoId,
        @NotNull Long areaVerdeId,
        String areaNombre,
        LocalDate fechaProgramada,
        String responsable,
        @Size(max = MAX_REPORTE_IDS) List<@NotNull Long> reporteIds) {

    public static final String TIPOS_VALIDOS =
            "MANTENIMIENTO_PROGRAMADO|MANTENIMIENTO_INICIADO|MANTENIMIENTO_COMPLETADO";
    public static final int SCHEMA_VERSION = 1;
    public static final int MAX_REPORTE_IDS = 100;
    /** Origen de los eventos sintéticos que publica el simulador de ms-metricas. */
    public static final String ORIGEN_SIMULADOR = "simulador";

    /** true si el evento lo generó el simulador de ms-metricas (no es un mantenimiento real). */
    public boolean esSimulado() {
        return origen != null && ORIGEN_SIMULADOR.equalsIgnoreCase(origen.trim());
    }
}
