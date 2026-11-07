package com.areasverdes.areas.entity;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * Analítica histórica por área construida desde el stream Kafka "areasverdes.reportes.eventos".
 * Es independiente de los "reportesPendientes" (que mantiene el suscriptor RabbitMQ): aquí se
 * acumulan totales históricos (recibidos y resueltos) que no bajan cuando un reporte se resuelve.
 */
@Entity
@Table(name = "estadistica_area")
public class EstadisticaArea {

    @Id
    @Column(name = "area_verde_id")
    private Long areaVerdeId;

    @Column(name = "reportes_recibidos_total", nullable = false)
    private long reportesRecibidosTotal;

    @Column(name = "reportes_resueltos_total", nullable = false)
    private long reportesResueltosTotal;

    @Column(name = "ultimo_reporte_en")
    private Instant ultimoReporteEn;

    @Column(name = "ultimo_evento_id", length = 64)
    private String ultimoEventoId;

    @Column(name = "actualizado_en", nullable = false)
    private Instant actualizadoEn = Instant.now();

    protected EstadisticaArea() {
    }

    public EstadisticaArea(Long areaVerdeId) {
        this.areaVerdeId = areaVerdeId;
    }

    /** REPORTE_CREADO: suma un reporte recibido y avanza la fecha del último reporte. */
    public void registrarRecibido(Instant ocurridoEn) {
        reportesRecibidosTotal++;
        if (ocurridoEn != null && (ultimoReporteEn == null || ocurridoEn.isAfter(ultimoReporteEn))) {
            ultimoReporteEn = ocurridoEn;
        }
    }

    /** REPORTE_ESTADO_CAMBIADO a RESUELTO: suma un reporte resuelto. */
    public void registrarResuelto() {
        reportesResueltosTotal++;
    }

    public void marcarEvento(String eventId, Instant ahora) {
        this.ultimoEventoId = eventId;
        this.actualizadoEn = ahora;
    }

    public Long getAreaVerdeId() {
        return areaVerdeId;
    }

    public long getReportesRecibidosTotal() {
        return reportesRecibidosTotal;
    }

    public long getReportesResueltosTotal() {
        return reportesResueltosTotal;
    }

    public Instant getUltimoReporteEn() {
        return ultimoReporteEn;
    }

    public String getUltimoEventoId() {
        return ultimoEventoId;
    }

    public Instant getActualizadoEn() {
        return actualizadoEn;
    }
}
