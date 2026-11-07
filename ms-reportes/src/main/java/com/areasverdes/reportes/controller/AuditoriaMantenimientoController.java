package com.areasverdes.reportes.controller;

import com.areasverdes.reportes.auditoria.AuditoriaMantenimientoResponse;
import com.areasverdes.reportes.auditoria.AuditoriaMantenimientoService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/** Auditoría de mantenimientos recibida por Kafka (group reportes-auditoria). Solo Admin. */
@RestController
@RequestMapping("/api/reportes/auditoria-mantenimientos")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class AuditoriaMantenimientoController {

    static final int LIMITE_MAXIMO = 200;

    private final AuditoriaMantenimientoService auditoriaService;

    public AuditoriaMantenimientoController(AuditoriaMantenimientoService auditoriaService) {
        this.auditoriaService = auditoriaService;
    }

    /** Últimos N registros de auditoría (más recientes primero). */
    @GetMapping
    public List<AuditoriaMantenimientoResponse> ultimos(@RequestParam(defaultValue = "50") int limit) {
        if (limit < 1 || limit > LIMITE_MAXIMO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "limit debe estar entre 1 y " + LIMITE_MAXIMO);
        }
        return auditoriaService.ultimos(limit).stream().map(AuditoriaMantenimientoResponse::from).toList();
    }
}
