package com.areasverdes.rabbitadmin.controller;

import com.areasverdes.rabbitadmin.dto.QueueRequest;
import com.areasverdes.rabbitadmin.dto.QueueResponse;
import com.areasverdes.rabbitadmin.dto.ReglasNombre;
import com.areasverdes.rabbitadmin.service.RabbitAdminService;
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

/** Colas de RabbitMQ. Solo Admin. */
@RestController
@RequestMapping("/api/admin/queues")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class QueueAdminController {

    private static final Logger log = LoggerFactory.getLogger(QueueAdminController.class);

    private final RabbitAdminService servicio;

    public QueueAdminController(RabbitAdminService servicio) {
        this.servicio = servicio;
    }

    @PostMapping
    public ResponseEntity<QueueResponse> crear(@Valid @RequestBody QueueRequest solicitud, @AuthenticationPrincipal Jwt jwt) {
        QueueResponse creada = servicio.crearCola(solicitud);
        log.info("[RABBIT-ADMIN] {} creó la cola '{}' (tipo={}, durable={})",
                UsuarioActual.de(jwt), creada.name(), creada.type(), creada.durable());
        URI ubicacion = ServletUriComponentsBuilder.fromCurrentRequest().path("/{name}").buildAndExpand(creada.name()).toUri();
        return ResponseEntity.created(ubicacion).body(creada);
    }

    @GetMapping
    public List<QueueResponse> listar() {
        return servicio.listarColas();
    }

    @GetMapping("/{name}")
    public QueueResponse obtener(
            @PathVariable @Pattern(regexp = ReglasNombre.PATRON_NOMBRE, message = ReglasNombre.MENSAJE_NOMBRE) String name) {
        return servicio.obtenerCola(name);
    }

    /** ifUnused: solo borra si no tiene consumidores. ifEmpty: solo borra si no tiene mensajes. */
    @DeleteMapping("/{name}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(
            @PathVariable @Pattern(regexp = ReglasNombre.PATRON_NOMBRE, message = ReglasNombre.MENSAJE_NOMBRE) String name,
            @RequestParam(defaultValue = "false") boolean ifUnused,
            @RequestParam(defaultValue = "false") boolean ifEmpty,
            @AuthenticationPrincipal Jwt jwt) {
        servicio.eliminarCola(name, ifUnused, ifEmpty);
        log.warn("[RABBIT-ADMIN] {} eliminó la cola '{}' (ifUnused={}, ifEmpty={})", UsuarioActual.de(jwt), name, ifUnused, ifEmpty);
    }
}
