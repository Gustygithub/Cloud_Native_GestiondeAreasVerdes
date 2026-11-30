package com.areasverdes.reportes.controller;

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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Administración de las dead letter queues (una por cola de trabajo). Solo Admin.
 *
 * Todos los endpoints aceptan {@code ?cola=} opcional (el nombre de una DLQ, o el de su cola de origen):
 * sin parámetro operan sobre TODAS las DLQ, que es lo que espera el panel de Mensajería. Con una cola
 * desconocida responden 404.
 */
@RestController
@RequestMapping("/api/admin/dlq")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class DlqAdminController {

    private static final Logger log = LoggerFactory.getLogger(DlqAdminController.class);

    /** Valor de {@code cola} en las respuestas que abarcan todas las DLQ. */
    static final String TODAS = "todas";

    private final DlqAdminService dlqAdminService;

    public DlqAdminController(DlqAdminService dlqAdminService) {
        this.dlqAdminService = dlqAdminService;
    }

    /**
     * Cantidad de mensajes. {@code mensajes} es el total de las DLQ abarcadas (el único campo que lee el
     * panel); {@code colas} detalla cuántos hay en cada una.
     */
    @GetMapping("/count")
    public Map<String, Object> contar(@RequestParam(required = false) String cola) {
        Map<String, Long> porDlq = dlqAdminService.contarPorDlq(cola);
        Map<String, Object> respuesta = new LinkedHashMap<>();
        respuesta.put("cola", nombreAbarcado(cola, porDlq.keySet()));
        respuesta.put("mensajes", porDlq.values().stream().mapToLong(Long::longValue).sum());
        respuesta.put("colas", porDlq);
        return respuesta;
    }

    /** Lista mensajes SIN consumirlos (quedan en su DLQ). El límite es el total entre las DLQ abarcadas. */
    @GetMapping
    public List<MensajeDlq> listar(@RequestParam(defaultValue = "20") int limit,
                                   @RequestParam(required = false) String cola,
                                   @AuthenticationPrincipal Jwt jwt) {
        validarLimite(limit);
        // DEBUG: el panel de Mensajería lo consulta periódicamente (auto-actualizar).
        log.debug("[DLQ] {} solicitó inspeccionar hasta {} mensaje(s) ({})", usuario(jwt), limit, descripcion(cola));
        return dlqAdminService.listar(limit, cola);
    }

    /** Republica cada mensaje solo en la cola donde murió (x-death) y elimina de su DLQ lo republicado. */
    @PostMapping("/reprocesar")
    public ResultadoReproceso reprocesar(@RequestParam(defaultValue = "100") int limit,
                                         @RequestParam(required = false) String cola,
                                         @AuthenticationPrincipal Jwt jwt) {
        validarLimite(limit);
        log.info("[DLQ] {} solicitó reprocesar hasta {} mensaje(s) ({})", usuario(jwt), limit, descripcion(cola));
        return dlqAdminService.reprocesar(limit, cola);
    }

    @DeleteMapping
    public Map<String, Object> purgar(@RequestParam(required = false) String cola, @AuthenticationPrincipal Jwt jwt) {
        log.warn("[DLQ] {} solicitó PURGAR la DLQ ({})", usuario(jwt), descripcion(cola));
        return Map.of("eliminados", dlqAdminService.purgar(cola));
    }

    private static String nombreAbarcado(String cola, java.util.Collection<String> abarcadas) {
        return abarcadas.size() == 1 && cola != null && !cola.isBlank() ? abarcadas.iterator().next() : TODAS;
    }

    private static String descripcion(String cola) {
        return cola == null || cola.isBlank() ? "todas las DLQ" : cola;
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
