package com.areasverdes.areas.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.List;

public class MantenimientoRequest {

    @NotNull
    private Long areaVerdeId;

    @NotNull
    private LocalDate fechaProgramada;

    private String responsable;

    @NotEmpty
    private List<Long> reporteIds;

    public Long getAreaVerdeId() {
        return areaVerdeId;
    }

    public void setAreaVerdeId(Long areaVerdeId) {
        this.areaVerdeId = areaVerdeId;
    }

    public LocalDate getFechaProgramada() {
        return fechaProgramada;
    }

    public void setFechaProgramada(LocalDate fechaProgramada) {
        this.fechaProgramada = fechaProgramada;
    }

    public String getResponsable() {
        return responsable;
    }

    public void setResponsable(String responsable) {
        this.responsable = responsable;
    }

    public List<Long> getReporteIds() {
        return reporteIds;
    }

    public void setReporteIds(List<Long> reporteIds) {
        this.reporteIds = reporteIds;
    }
}
