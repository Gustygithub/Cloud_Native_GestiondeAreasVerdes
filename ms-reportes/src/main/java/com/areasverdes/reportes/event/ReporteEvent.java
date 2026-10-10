package com.areasverdes.reportes.event;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.Instant;
import java.util.Locale;

/**
 * Evento de reporte publicado en el topic exchange "reportes.events" (Publish/Subscribe).
 * Viaja como JSON; cada suscriptor tiene su propia copia del record.
 *
 * @param categoria nombre de CategoriaReporte (PODA, BASURA, ...)
 * @param estado    PENDIENTE al crearse, RESUELTO al resolverse
 */
public record ReporteEvent(
        Long reporteId,
        Long areaVerdeId,
        String areaVerdeNombre,
        String categoria,
        String estado,
        String ciudadanoEmail,
        Instant ocurridoEn) {

    /** Foto del reporte en este momento. La routing key se deriva de su estado (ver routingKey()). */
    public static ReporteEvent de(Reporte r) {
        String email = r.getCiudadano() != null ? r.getCiudadano().getEmail() : r.getCreadoPor();
        return new ReporteEvent(r.getId(), r.getAreaVerdeId(), r.getAreaVerdeNombre(),
                r.getCategoria().name(), r.getEstado().name(), email, Instant.now());
    }

    /**
     * Routing key según el estado: "reporte.resuelto.&lt;categoria&gt;" si está RESUELTO y
     * "reporte.creado.&lt;categoria&gt;" en otro caso (un reporte nuevo está PENDIENTE).
     * La categoría va en minúscula, p. ej. reporte.creado.poda. No se serializa.
     */
    @JsonIgnore
    public String routingKey() {
        String prefijo = EstadoReporte.RESUELTO.name().equals(estado)
                ? RabbitNames.RK_REPORTE_RESUELTO_PREFIJO
                : RabbitNames.RK_REPORTE_CREADO_PREFIJO;
        return prefijo + categoria.toLowerCase(Locale.ROOT);
    }
}
