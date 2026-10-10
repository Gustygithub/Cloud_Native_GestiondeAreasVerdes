package com.areasverdes.areas.repository;

import com.areasverdes.areas.entity.ReportePendiente;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ReportePendienteRepository extends JpaRepository<ReportePendiente, Long> {

    boolean existsByReporteId(Long reporteId);

    /** Devuelve cuántos registros eliminó (0 si el reporte no estaba pendiente). */
    long deleteByReporteId(Long reporteId);

    long countByAreaVerdeId(Long areaVerdeId);
}
