package com.areasverdes.reportes.controller;

import com.areasverdes.reportes.mensajeria.EstadoMensajeria;
import com.areasverdes.reportes.mensajeria.MensajeriaMonitor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Estado de las colas de mantenimiento y alertas activas. Solo Admin. */
@RestController
@RequestMapping("/api/admin/mensajeria")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class MensajeriaController {

    private final MensajeriaMonitor monitor;

    public MensajeriaController(MensajeriaMonitor monitor) {
        this.monitor = monitor;
    }

    /** Hace una revisión en el momento (no espera al próximo ciclo) y devuelve la foto. */
    @GetMapping("/estado")
    public EstadoMensajeria estado() {
        return monitor.revisar();
    }
}
