package com.areasverdes.areas.entity;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * Un reporte de ms-reportes que sigue pendiente en un área. Lo mantiene el suscriptor Pub/Sub:
 * se inserta con "reporte.creado.*" y se elimina con "reporte.resuelto.*".
 *
 * reporteId es ÚNICO: es la clave de idempotencia. Si el mismo evento llega dos veces (entrega
 * at-least-once), el segundo no agrega nada.
 */
@Entity
@Table(name = "reporte_pendiente",
       uniqueConstraints = @UniqueConstraint(name = "uk_reporte_pendiente_reporte", columnNames = "reporte_id"),
       indexes = @Index(name = "ix_reporte_pendiente_area", columnList = "area_verde_id"))
public class ReportePendiente {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "reporte_id", nullable = false)
    private Long reporteId;

    @Column(name = "area_verde_id", nullable = false)
    private Long areaVerdeId;

    @Column(name = "registrado_en", nullable = false)
    private Instant registradoEn = Instant.now();

    protected ReportePendiente() {
    }

    public ReportePendiente(Long reporteId, Long areaVerdeId) {
        this.reporteId = reporteId;
        this.areaVerdeId = areaVerdeId;
    }

    public Long getId() {
        return id;
    }

    public Long getReporteId() {
        return reporteId;
    }

    public Long getAreaVerdeId() {
        return areaVerdeId;
    }

    public Instant getRegistradoEn() {
        return registradoEn;
    }
}
