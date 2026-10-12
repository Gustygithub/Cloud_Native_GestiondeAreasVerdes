package com.areasverdes.reportes.controller;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.mensajeria.DlqAdminService;
import com.areasverdes.reportes.mensajeria.MensajeDlq;
import com.areasverdes.reportes.mensajeria.ResultadoReproceso;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

/** Administración de la dead letter queue de mantenimientos. Solo Admin. */
@RestController
@RequestMapping("/api/admin/dlq")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class DlqAdminController {

    private static final Logger log = LoggerFactory.getLogger(DlqAdminController.class);

    private final DlqAdminService dlqAdminService;

    public DlqAdminController(DlqAdminService dlqAdminService) {
        this.dlqAdminService = dlqAdminService;
    }

    @GetMapping("/count")
    public Map<String, Object> contar() {
        return Map.of("cola", RabbitNames.MANTENIMIENTO_DLQ, "mensajes", dlqAdminService.contar());
    }

    /** Lista mensajes SIN consumirlos (quedan en la DLQ). */
    @GetMapping
    public List<MensajeDlq> listar(@RequestParam(defaultValue = "20") int limit, @AuthenticationPrincipal Jwt jwt) {
        validarLimite(limit);
        // DEBUG: el panel de Mensajería lo consulta periódicamente (auto-actualizar).
        log.debug("[DLQ] {} solicitó inspeccionar hasta {} mensaje(s)", usuario(jwt), limit);
        return dlqAdminService.listar(limit);
    }

    /** Republica cada mensaje solo en la cola donde murió (x-death) y elimina de la DLQ lo republicado. */
    @PostMapping("/reprocesar")
    public ResultadoReproceso reprocesar(@RequestParam(defaultValue = "100") int limit, @AuthenticationPrincipal Jwt jwt) {
        validarLimite(limit);
        log.info("[DLQ] {} solicitó reprocesar hasta {} mensaje(s)", usuario(jwt), limit);
        return dlqAdminService.reprocesar(limit);
    }

    @DeleteMapping
    public Map<String, Object> purgar(@AuthenticationPrincipal Jwt jwt) {
        log.warn("[DLQ] {} solicitó PURGAR la DLQ", usuario(jwt));
        return Map.of("eliminados", dlqAdminService.purgar());
    }

    private static void validarLimite(int limit) {
        if (limit < 1 || limit > DlqAdminService.LIMITE_MAXIMO) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "limit debe estar entre 1 y " + DlqAdminService.LIMITE_MAXIMO);
        }
    }

    static String usuario(Jwt jwt) {
        if (jwt == null) {
            return "desconocido";
        }
        String preferred = jwt.getClaimAsString("preferred_username");
        return preferred != null ? preferred : jwt.getSubject();
    }
}
