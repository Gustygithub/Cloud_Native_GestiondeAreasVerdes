package com.areasverdes.areas.controller;

import com.areasverdes.areas.dto.EstadoMantenimientoUpdateRequest;
import com.areasverdes.areas.dto.MantenimientoRequest;
import com.areasverdes.areas.dto.MantenimientoResponse;
import com.areasverdes.areas.service.MantenimientoService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/mantenimientos")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class MantenimientoController {

    private final MantenimientoService mantenimientoService;

    public MantenimientoController(MantenimientoService mantenimientoService) {
        this.mantenimientoService = mantenimientoService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public MantenimientoResponse programar(@Valid @RequestBody MantenimientoRequest request) {
        return MantenimientoResponse.from(mantenimientoService.programarMantenimiento(request));
    }

    @GetMapping
    public List<MantenimientoResponse> listar() {
        return mantenimientoService.listarTodos().stream().map(MantenimientoResponse::from).toList();
    }

    @GetMapping("/{id}")
    public MantenimientoResponse obtener(@PathVariable Long id) {
        return MantenimientoResponse.from(mantenimientoService.obtenerMantenimiento(id));
    }

    @PatchMapping("/{id}/estado")
    public MantenimientoResponse actualizarEstado(@PathVariable Long id, @Valid @RequestBody EstadoMantenimientoUpdateRequest request) {
        return MantenimientoResponse.from(mantenimientoService.actualizarEstado(id, request.getEstado()));
    }
}
