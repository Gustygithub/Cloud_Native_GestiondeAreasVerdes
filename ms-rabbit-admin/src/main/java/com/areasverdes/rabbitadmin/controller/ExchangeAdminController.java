package com.areasverdes.rabbitadmin.controller;

import com.areasverdes.rabbitadmin.dto.ExchangeRequest;
import com.areasverdes.rabbitadmin.dto.ExchangeResponse;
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

/** Exchanges de RabbitMQ. Solo Admin. */
@RestController
@RequestMapping("/api/admin/exchanges")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class ExchangeAdminController {

    private static final Logger log = LoggerFactory.getLogger(ExchangeAdminController.class);

    private final RabbitAdminService servicio;

    public ExchangeAdminController(RabbitAdminService servicio) {
        this.servicio = servicio;
    }

    @PostMapping
    public ResponseEntity<ExchangeResponse> crear(@Valid @RequestBody ExchangeRequest solicitud, @AuthenticationPrincipal Jwt jwt) {
        ExchangeResponse creado = servicio.crearExchange(solicitud);
        log.info("[RABBIT-ADMIN] {} creó el exchange '{}' (tipo={}, durable={})",
                UsuarioActual.de(jwt), creado.name(), creado.type(), creado.durable());
        URI ubicacion = ServletUriComponentsBuilder.fromCurrentRequest().path("/{name}").buildAndExpand(creado.name()).toUri();
        return ResponseEntity.created(ubicacion).body(creado);
    }

    @GetMapping
    public List<ExchangeResponse> listar() {
        return servicio.listarExchanges();
    }

    @DeleteMapping("/{name}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(
            @PathVariable @Pattern(regexp = ReglasNombre.PATRON_NOMBRE, message = ReglasNombre.MENSAJE_NOMBRE) String name,
            @AuthenticationPrincipal Jwt jwt) {
        servicio.eliminarExchange(name);
        log.warn("[RABBIT-ADMIN] {} eliminó el exchange '{}'", UsuarioActual.de(jwt), name);
    }
}
