package com.areasverdes.metricas.controller;

import com.areasverdes.metricas.dto.MetricasAreaResponse;
import com.areasverdes.metricas.dto.MetricasGlobalesResponse;
import com.areasverdes.metricas.service.MetricasService;
import com.areasverdes.metricas.service.MetricasStreamService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

/**
 * Métricas en tiempo real calculadas desde los eventos de Kafka. Solo Admin.
 * El stream SSE también exige el JWT: el frontend lo lee con fetch + header Authorization
 * (EventSource del navegador no permite mandar headers).
 */
@RestController
@RequestMapping("/api/metricas")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class MetricasController {

    private static final Logger log = LoggerFactory.getLogger(MetricasController.class);

    private final MetricasService metricasService;
    private final MetricasStreamService streamService;

    public MetricasController(MetricasService metricasService, MetricasStreamService streamService) {
        this.metricasService = metricasService;
        this.streamService = streamService;
    }

    @GetMapping
    public MetricasGlobalesResponse globales() {
        return metricasService.metricasGlobales();
    }

    @GetMapping("/areas")
    public List<MetricasAreaResponse> porArea() {
        return metricasService.metricasPorArea();
    }

    @GetMapping(path = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter stream(@AuthenticationPrincipal Jwt jwt) {
        log.info("[SSE] {} abrió el stream de métricas", UsuarioActual.de(jwt));
        return streamService.suscribir();
    }
}
