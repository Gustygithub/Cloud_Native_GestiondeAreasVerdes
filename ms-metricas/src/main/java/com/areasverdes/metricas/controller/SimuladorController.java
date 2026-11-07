package com.areasverdes.metricas.controller;

import com.areasverdes.metricas.dto.EstadoSimuladorResponse;
import com.areasverdes.metricas.dto.MensajeInvalidoResponse;
import com.areasverdes.metricas.simulador.SimuladorEventosService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

/** Simulador de eventos de Kafka para la demo (flujo continuo, consumer lag y DLT). Solo Admin. */
@RestController
@RequestMapping("/api/metricas/simulador")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class SimuladorController {

    private static final Logger log = LoggerFactory.getLogger(SimuladorController.class);

    private final SimuladorEventosService simulador;

    public SimuladorController(SimuladorEventosService simulador) {
        this.simulador = simulador;
    }

    @GetMapping
    public EstadoSimuladorResponse estado() {
        return simulador.estado();
    }

    @PostMapping("/iniciar")
    public ResponseEntity<EstadoSimuladorResponse> iniciar(@RequestParam(defaultValue = "10") int eventosPorSegundo,
                                                           @RequestParam(defaultValue = "60") int duracionSegundos,
                                                           @AuthenticationPrincipal Jwt jwt) {
        EstadoSimuladorResponse estado = simulador.iniciar(eventosPorSegundo, duracionSegundos);
        log.info("[SIMULADOR] {} inició el simulador: {} eventos/s durante {} s",
                UsuarioActual.de(jwt), eventosPorSegundo, duracionSegundos);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(estado);
    }

    @PostMapping("/detener")
    public EstadoSimuladorResponse detener(@AuthenticationPrincipal Jwt jwt) {
        log.info("[SIMULADOR] {} detuvo el simulador", UsuarioActual.de(jwt));
        return simulador.detener();
    }

    /** tipo=json (bytes que no son JSON) o tipo=validacion (JSON sin campos obligatorios). */
    @PostMapping("/invalido")
    public ResponseEntity<MensajeInvalidoResponse> invalido(@RequestParam(defaultValue = "json") String tipo,
                                                            @AuthenticationPrincipal Jwt jwt) {
        MensajeInvalidoResponse respuesta = simulador.publicarInvalido(tipo);
        log.info("[SIMULADOR] {} publicó un mensaje inválido ({}) en {}", UsuarioActual.de(jwt), tipo, respuesta.topico());
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(respuesta);
    }
}
