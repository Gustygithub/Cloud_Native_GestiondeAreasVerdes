package com.areasverdes.reportes.outbox;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/** Visibilidad del outbox de ms-reportes. Solo Admin. */
@RestController
@RequestMapping("/api/admin/outbox")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class OutboxController {

    private final OutboxService outboxService;

    public OutboxController(OutboxService outboxService) {
        this.outboxService = outboxService;
    }

    @GetMapping
    public OutboxResumen resumen() {
        return outboxService.resumen();
    }

    @PostMapping("/reintentar-fallidos")
    public Map<String, Object> reintentarFallidos() {
        return Map.of("reintentados", outboxService.reintentarFallidos());
    }
}
