package com.areasverdes.reportes.dto;

import com.areasverdes.reportes.entity.EstadoReporte;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * Cambio de estado EN LOTE (lo envía ms-areas al programar/completar un mantenimiento).
 * Endpoint idempotente: reenviarlo produce el mismo resultado.
 */
public class EstadoReportesLoteRequest {

    @NotEmpty
    private List<Long> reporteIds;

    @NotNull
    private EstadoReporte estado;

    /** Opcional: si viene, asocia los reportes a ese mantenimiento. */
    private Long mantenimientoId;

    public List<Long> getReporteIds() {
        return reporteIds;
    }

    public void setReporteIds(List<Long> reporteIds) {
        this.reporteIds = reporteIds;
    }

    public EstadoReporte getEstado() {
        return estado;
    }

    public void setEstado(EstadoReporte estado) {
        this.estado = estado;
    }

    public Long getMantenimientoId() {
        return mantenimientoId;
    }

    public void setMantenimientoId(Long mantenimientoId) {
        this.mantenimientoId = mantenimientoId;
    }
}
