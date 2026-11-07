package com.areasverdes.areas.controller;

import com.areasverdes.areas.dto.EstadisticaAreaResponse;
import com.areasverdes.areas.service.EstadisticaAreaService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Estadísticas históricas por área (consumidor Kafka del stream de reportes). Solo Admin.
 * "/estadisticas" es un literal, así que Spring lo prefiere frente a "/{id}" de AreaVerdeController.
 */
@RestController
@RequestMapping("/api/areas-verdes")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class EstadisticaAreaController {

    private final EstadisticaAreaService estadisticaAreaService;

    public EstadisticaAreaController(EstadisticaAreaService estadisticaAreaService) {
        this.estadisticaAreaService = estadisticaAreaService;
    }

    @GetMapping("/estadisticas")
    public List<EstadisticaAreaResponse> listar() {
        return estadisticaAreaService.listar();
    }

    @GetMapping("/{id}/estadisticas")
    public EstadisticaAreaResponse obtener(@PathVariable Long id) {
        return estadisticaAreaService.obtener(id);
    }
}
