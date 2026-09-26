package com.areasverdes.reportes.controller;

import com.areasverdes.reportes.dto.EstadoReporteUpdateRequest;
import com.areasverdes.reportes.dto.EstadoReportesLoteRequest;
import com.areasverdes.reportes.dto.ReporteRequest;
import com.areasverdes.reportes.dto.ReporteResponse;
import com.areasverdes.reportes.service.ReporteService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/reportes")
public class ReporteController {

    private final ReporteService reporteService;

    public ReporteController(ReporteService reporteService) {
        this.reporteService = reporteService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyAuthority('ROLE_Admin', 'ROLE_Ciudadano')")
    public ReporteResponse crear(@Valid @RequestBody ReporteRequest request, @AuthenticationPrincipal Jwt jwt) {
        return ReporteResponse.from(reporteService.crearReporte(request, extraerEmail(jwt), extraerNombre(jwt)));
    }

    /** El ciudadano ve solo sus propios reportes (filtra por el email del token, no por un id manipulable). */
    @GetMapping("/mios")
    @PreAuthorize("hasAnyAuthority('ROLE_Admin', 'ROLE_Ciudadano')")
    public List<ReporteResponse> misReportes(@AuthenticationPrincipal Jwt jwt) {
        return reporteService.listarPorCiudadano(extraerEmail(jwt)).stream().map(ReporteResponse::from).toList();
    }

    @GetMapping
    @PreAuthorize("hasAuthority('ROLE_Admin')")
    public List<ReporteResponse> listarTodos() {
        return reporteService.listarTodos().stream().map(ReporteResponse::from).toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_Admin', 'ROLE_Ciudadano')")
    public ReporteResponse obtener(@PathVariable Long id) {
        return ReporteResponse.from(reporteService.obtenerReporte(id));
    }

    @PatchMapping("/{id}/estado")
    @PreAuthorize("hasAuthority('ROLE_Admin')")
    public ReporteResponse actualizarEstado(@PathVariable Long id, @Valid @RequestBody EstadoReporteUpdateRequest request) {
        return ReporteResponse.from(reporteService.actualizarEstado(id, request.getEstado()));
    }

    /**
     * Cambio de estado EN LOTE (idempotente). Solo Admin. El flujo de mantenimientos ya no
     * lo usa (ahora llega por RabbitMQ, ver MantenimientoEventListener); se mantiene para
     * cambios manuales en lote.
     */
    @PatchMapping("/estado")
    @PreAuthorize("hasAuthority('ROLE_Admin')")
    public List<ReporteResponse> cambiarEstadoLote(@Valid @RequestBody EstadoReportesLoteRequest request) {
        return reporteService
                .cambiarEstadoLote(request.getReporteIds(), request.getEstado(), request.getMantenimientoId())
                .stream().map(ReporteResponse::from).toList();
    }

    private String extraerEmail(Jwt jwt) {
        String preferredUsername = jwt.getClaimAsString("preferred_username");
        return preferredUsername != null ? preferredUsername : jwt.getSubject();
    }

    private String extraerNombre(Jwt jwt) {
        String nombre = jwt.getClaimAsString("name");
        return nombre != null ? nombre : extraerEmail(jwt);
    }
}
