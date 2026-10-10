package com.areasverdes.reportes.controller;

import com.areasverdes.reportes.mensajeria.SimuladorFalla;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

/**
 * Interruptor de falla simulada del consumidor. Solo existe con el perfil "local": en prod
 * el endpoint responde 404 (y el frontend oculta el toggle).
 */
@RestController
@Profile("local")
@RequestMapping("/api/admin/dlq/simular-falla")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class SimulacionFallaController {

    private static final Logger log = LoggerFactory.getLogger(SimulacionFallaController.class);

    private final SimuladorFalla simuladorFalla;

    public SimulacionFallaController(SimuladorFalla simuladorFalla) {
        this.simuladorFalla = simuladorFalla;
    }

    @GetMapping
    public Map<String, Object> estado() {
        return Map.of("activo", simuladorFalla.isActivo());
    }

    @PostMapping
    public Map<String, Object> cambiar(@RequestParam boolean activo, @AuthenticationPrincipal Jwt jwt) {
        simuladorFalla.setActivo(activo);
        log.warn("[DLQ] Simulación de falla {} por {}", activo ? "ACTIVADA" : "DESACTIVADA", DlqAdminController.usuario(jwt));
        return Map.of("activo", simuladorFalla.isActivo());
    }
}
