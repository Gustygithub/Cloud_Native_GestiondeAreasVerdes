package com.areasverdes.rabbitadmin.controller;

import com.areasverdes.rabbitadmin.dto.BindingRequest;
import com.areasverdes.rabbitadmin.dto.BindingResponse;
import com.areasverdes.rabbitadmin.dto.ReglasNombre;
import com.areasverdes.rabbitadmin.service.RabbitAdminService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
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

/** Bindings (exchange → cola) de RabbitMQ. Solo Admin. */
@RestController
@RequestMapping("/api/admin/bindings")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class BindingAdminController {

    private static final Logger log = LoggerFactory.getLogger(BindingAdminController.class);

    private final RabbitAdminService servicio;

    public BindingAdminController(RabbitAdminService servicio) {
        this.servicio = servicio;
    }

    @PostMapping
    public ResponseEntity<BindingResponse> crear(@Valid @RequestBody BindingRequest solicitud, @AuthenticationPrincipal Jwt jwt) {
        BindingResponse creado = servicio.crearBinding(solicitud);
        log.info("[RABBIT-ADMIN] {} creó el binding {} -> {} (routingKey='{}')",
                UsuarioActual.de(jwt), creado.exchange(), creado.queue(), creado.routingKey());
        URI ubicacion = ServletUriComponentsBuilder.fromCurrentRequest().queryParam("queue", creado.queue()).build().toUri();
        return ResponseEntity.created(ubicacion).body(creado);
    }

    /** Sin {@code queue} lista todos los bindings hacia colas; con {@code queue}, solo los de esa cola. */
    @GetMapping
    public List<BindingResponse> listar(
            @RequestParam(required = false)
            @Pattern(regexp = ReglasNombre.PATRON_NOMBRE_OPCIONAL, message = ReglasNombre.MENSAJE_NOMBRE) String queue) {
        return servicio.listarBindings(queue);
    }

    /** Un binding se identifica por (queue, exchange, routingKey), que van como query params. */
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(
            @RequestParam @NotBlank(message = "la cola es obligatoria")
            @Pattern(regexp = ReglasNombre.PATRON_NOMBRE, message = ReglasNombre.MENSAJE_NOMBRE) String queue,
            @RequestParam @NotBlank(message = "el exchange es obligatorio")
            @Pattern(regexp = ReglasNombre.PATRON_NOMBRE, message = ReglasNombre.MENSAJE_NOMBRE) String exchange,
            @RequestParam(defaultValue = "")
            @Pattern(regexp = ReglasNombre.PATRON_ROUTING_KEY, message = ReglasNombre.MENSAJE_ROUTING_KEY) String routingKey,
            @AuthenticationPrincipal Jwt jwt) {
        servicio.eliminarBinding(queue, exchange, routingKey);
        log.warn("[RABBIT-ADMIN] {} eliminó el binding {} -> {} (routingKey='{}')", UsuarioActual.de(jwt), exchange, queue, routingKey);
    }
}
