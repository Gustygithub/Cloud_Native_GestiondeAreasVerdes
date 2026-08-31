package com.pedidos360.controller;

import com.pedidos360.dto.EstadoReporteUpdateRequest;
import com.pedidos360.dto.ReporteRequest;
import com.pedidos360.dto.ReporteResponse;
import com.pedidos360.service.ReporteService;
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

    private String extraerEmail(Jwt jwt) {
        String preferredUsername = jwt.getClaimAsString("preferred_username");
        return preferredUsername != null ? preferredUsername : jwt.getSubject();
    }

    private String extraerNombre(Jwt jwt) {
        String nombre = jwt.getClaimAsString("name");
        return nombre != null ? nombre : extraerEmail(jwt);
    }
}
