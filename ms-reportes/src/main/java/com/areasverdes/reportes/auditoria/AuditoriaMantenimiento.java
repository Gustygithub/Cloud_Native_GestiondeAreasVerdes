package com.areasverdes.reportes.auditoria;

import jakarta.persistence.*;

import java.time.Instant;

/**
 * Registro de auditoría de un evento de mantenimiento recibido por Kafka. event_id es UNIQUE:
 * si el mismo evento se reentrega (at-least-once), no se duplica el registro (idempotencia).
 * "partition" y "offset" son palabras reservadas en SQL: las columnas se llaman distinto.
 */
@Entity
@Table(name = "auditoria_mantenimiento",
        uniqueConstraints = @UniqueConstraint(name = "uk_auditoria_mant_event_id", columnNames = "event_id"),
        indexes = @Index(name = "ix_auditoria_mant_mantenimiento", columnList = "mantenimiento_id"))
public class AuditoriaMantenimiento {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "event_id", nullable = false, length = 64)
    private String eventId;

    @Column(nullable = false, length = 40)
    private String tipo;

    @Column(name = "mantenimiento_id", nullable = false)
    private Long mantenimientoId;

    @Column(name = "area_verde_id", nullable = false)
    private Long areaVerdeId;

    /** IDs de reportes separados por coma (p. ej. "1,5,9"); vacío si no hay. */
    @Column(name = "reporte_ids", length = 2000)
    private String reporteIds;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "recibido_en", nullable = false)
    private Instant recibidoEn;

    @Column(name = "particion", nullable = false)
    private int partition;

    @Column(name = "desplazamiento", nullable = false)
    private long offset;

    protected AuditoriaMantenimiento() {
    }

    public AuditoriaMantenimiento(String eventId, String tipo, Long mantenimientoId, Long areaVerdeId,
                                  String reporteIds, Instant occurredAt, Instant recibidoEn,
                                  int partition, long offset) {
        this.eventId = eventId;
        this.tipo = tipo;
        this.mantenimientoId = mantenimientoId;
        this.areaVerdeId = areaVerdeId;
        this.reporteIds = reporteIds;
        this.occurredAt = occurredAt;
        this.recibidoEn = recibidoEn;
        this.partition = partition;
        this.offset = offset;
    }

    public Long getId() { return id; }
    public String getEventId() { return eventId; }
    public String getTipo() { return tipo; }
    public Long getMantenimientoId() { return mantenimientoId; }
    public Long getAreaVerdeId() { return areaVerdeId; }
    public String getReporteIds() { return reporteIds; }
    public Instant getOccurredAt() { return occurredAt; }
    public Instant getRecibidoEn() { return recibidoEn; }
    public int getPartition() { return partition; }
    public long getOffset() { return offset; }
}
