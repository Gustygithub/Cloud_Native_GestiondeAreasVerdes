package com.areasverdes.areas.service;

import com.areasverdes.areas.entity.ReportePendiente;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import com.areasverdes.areas.repository.ReportePendienteRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reportes pendientes por área, alimentado por eventos de ms-reportes. Ambas operaciones son
 * IDEMPOTENTES: RabbitMQ entrega at-least-once, así que el mismo evento puede llegar más de una vez.
 */
@Service
public class ReportesPendientesService {

    private final ReportePendienteRepository reportePendienteRepository;
    private final AreaVerdeRepository areaVerdeRepository;

    public ReportesPendientesService(ReportePendienteRepository reportePendienteRepository,
                                     AreaVerdeRepository areaVerdeRepository) {
        this.reportePendienteRepository = reportePendienteRepository;
        this.areaVerdeRepository = areaVerdeRepository;
    }

    /**
     * Resultado de aplicar un evento.
     *
     * @param aplicado   false si el evento no cambió nada (duplicado, o resuelto sin creado previo)
     * @param pendientes reportes pendientes del área después de aplicarlo
     */
    public record Resultado(boolean aplicado, long pendientes) {
    }

    /** reporte.creado.*: registra el reporte como pendiente si todavía no lo estaba. */
    @Transactional
    public Resultado registrarCreado(Long reporteId, Long areaVerdeId) {
        if (!areaVerdeRepository.existsById(areaVerdeId)) {
            throw new EntityNotFoundException("Área verde no encontrada: " + areaVerdeId);
        }
        // Chequeo previo = camino normal para duplicados. La restricción UNIQUE de reporte_id es la
        // red de seguridad si dos entregas se cruzaran: el commit falla, el listener reintenta y en
        // el reintento el registro ya existe → se ignora.
        if (reportePendienteRepository.existsByReporteId(reporteId)) {
            return new Resultado(false, reportePendienteRepository.countByAreaVerdeId(areaVerdeId));
        }
        reportePendienteRepository.save(new ReportePendiente(reporteId, areaVerdeId));
        return new Resultado(true, reportePendienteRepository.countByAreaVerdeId(areaVerdeId));
    }

    /** reporte.resuelto.*: quita el pendiente si existe; si no existe, no hace nada. */
    @Transactional
    public Resultado registrarResuelto(Long reporteId, Long areaVerdeId) {
        long eliminados = reportePendienteRepository.deleteByReporteId(reporteId);
        return new Resultado(eliminados > 0, reportePendienteRepository.countByAreaVerdeId(areaVerdeId));
    }
}
