package com.areasverdes.kafkaadmin.controller;

import com.areasverdes.kafkaadmin.dto.ConfigsActualizadasResponse;
import com.areasverdes.kafkaadmin.dto.ParticionesRequest;
import com.areasverdes.kafkaadmin.dto.ParticionesResponse;
import com.areasverdes.kafkaadmin.dto.ReglasNombre;
import com.areasverdes.kafkaadmin.dto.TopicCreadoResponse;
import com.areasverdes.kafkaadmin.dto.TopicDetalleResponse;
import com.areasverdes.kafkaadmin.dto.TopicRequest;
import com.areasverdes.kafkaadmin.dto.TopicResumenResponse;
import com.areasverdes.kafkaadmin.dto.VerificacionPlataformaResponse;
import com.areasverdes.kafkaadmin.service.KafkaAdminService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;
import java.util.Map;

/**
 * Tópicos de Kafka: listar, consultar, crear, ajustar configs/particiones, eliminar y verificar que
 * los tópicos de la plataforma cumplen el contrato. Solo Admin.
 */
@RestController
@RequestMapping("/api/kafka/topics")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class TopicAdminController {

    private static final Logger log = LoggerFactory.getLogger(TopicAdminController.class);

    private final KafkaAdminService servicio;

    public TopicAdminController(KafkaAdminService servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    public List<TopicResumenResponse> listar(@RequestParam(defaultValue = "false") boolean incluirInternos) {
        return servicio.listarTopicos(incluirInternos);
    }

    /** Compara los tópicos de kafka-admin.plataforma con su especificación y devuelve las diferencias. */
    @GetMapping("/plataforma/verificacion")
    public VerificacionPlataformaResponse verificarPlataforma() {
        return servicio.verificarPlataforma();
    }

    @GetMapping("/{nombre}")
    public TopicDetalleResponse obtener(
            @PathVariable @Pattern(regexp = ReglasNombre.PATRON_TOPICO, message = ReglasNombre.MENSAJE_TOPICO) String nombre) {
        return servicio.obtenerTopico(nombre);
    }

    @PostMapping
    public ResponseEntity<TopicCreadoResponse> crear(@Valid @RequestBody TopicRequest solicitud, @AuthenticationPrincipal Jwt jwt) {
        TopicCreadoResponse creado = servicio.crearTopico(solicitud);
        log.info("[KAFKA-ADMIN] {} creó el tópico '{}' (particiones={}, RF={}, configs={})",
                UsuarioActual.de(jwt), creado.nombre(), creado.particiones(), creado.factorReplicacion(), creado.configs());
        URI ubicacion = ServletUriComponentsBuilder.fromCurrentRequest().path("/{nombre}").buildAndExpand(creado.nombre()).toUri();
        return ResponseEntity.created(ubicacion).body(creado);
    }

    /** Cuerpo: {"retention.ms": "86400000", "segment.ms": null} → SET retention.ms y DELETE (default) segment.ms. */
    @PatchMapping("/{nombre}/configs")
    public ConfigsActualizadasResponse actualizarConfigs(
            @PathVariable @Pattern(regexp = ReglasNombre.PATRON_TOPICO, message = ReglasNombre.MENSAJE_TOPICO) String nombre,
            @RequestBody Map<String, String> cambios,
            @AuthenticationPrincipal Jwt jwt) {
        ConfigsActualizadasResponse resultado = servicio.actualizarConfigs(nombre, cambios);
        log.info("[KAFKA-ADMIN] {} modificó las configs del tópico '{}' (aplicadas={}, restablecidas={})",
                UsuarioActual.de(jwt), nombre, resultado.aplicadas(), resultado.restablecidas());
        return resultado;
    }

    @PostMapping("/{nombre}/particiones")
    public ParticionesResponse ampliarParticiones(
            @PathVariable @Pattern(regexp = ReglasNombre.PATRON_TOPICO, message = ReglasNombre.MENSAJE_TOPICO) String nombre,
            @Valid @RequestBody ParticionesRequest solicitud,
            @AuthenticationPrincipal Jwt jwt) {
        ParticionesResponse resultado = servicio.ampliarParticiones(nombre, solicitud.total());
        log.warn("[KAFKA-ADMIN] {} amplió el tópico '{}' de {} a {} particiones (cambia el reparto por key){}",
                UsuarioActual.de(jwt), nombre, resultado.particionesAnteriores(), resultado.particionesActuales(),
                resultado.dltAmpliada() == null ? "" : "; también se amplió su DLT '" + resultado.dltAmpliada() + "'");
        return resultado;
    }

    @DeleteMapping("/{nombre}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(
            @PathVariable @Pattern(regexp = ReglasNombre.PATRON_TOPICO, message = ReglasNombre.MENSAJE_TOPICO) String nombre,
            @AuthenticationPrincipal Jwt jwt) {
        servicio.eliminarTopico(nombre);
        log.warn("[KAFKA-ADMIN] {} eliminó el tópico '{}'", UsuarioActual.de(jwt), nombre);
    }
}
