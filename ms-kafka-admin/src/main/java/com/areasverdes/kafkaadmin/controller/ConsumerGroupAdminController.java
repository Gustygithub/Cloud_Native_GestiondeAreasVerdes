package com.areasverdes.kafkaadmin.controller;

import com.areasverdes.kafkaadmin.dto.ConsumerGroupDetalleResponse;
import com.areasverdes.kafkaadmin.dto.ConsumerGroupResumenResponse;
import com.areasverdes.kafkaadmin.dto.ReglasNombre;
import com.areasverdes.kafkaadmin.dto.ResetOffsetsRequest;
import com.areasverdes.kafkaadmin.dto.ResetOffsetsResponse;
import com.areasverdes.kafkaadmin.service.KafkaAdminService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Consumer groups: estado, miembros, offsets y lag; reset de offsets y eliminación (solo grupos vacíos). Solo Admin. */
@RestController
@RequestMapping("/api/kafka/consumer-groups")
@PreAuthorize("hasAuthority('ROLE_Admin')")
public class ConsumerGroupAdminController {

    private static final Logger log = LoggerFactory.getLogger(ConsumerGroupAdminController.class);

    private final KafkaAdminService servicio;

    public ConsumerGroupAdminController(KafkaAdminService servicio) {
        this.servicio = servicio;
    }

    @GetMapping
    public List<ConsumerGroupResumenResponse> listar() {
        return servicio.listarConsumerGroups();
    }

    @GetMapping("/{groupId}")
    public ConsumerGroupDetalleResponse obtener(
            @PathVariable @Pattern(regexp = ReglasNombre.PATRON_GRUPO, message = ReglasNombre.MENSAJE_GRUPO) String groupId) {
        return servicio.obtenerConsumerGroup(groupId);
    }

    @PostMapping("/{groupId}/reset-offsets")
    public ResetOffsetsResponse resetearOffsets(
            @PathVariable @Pattern(regexp = ReglasNombre.PATRON_GRUPO, message = ReglasNombre.MENSAJE_GRUPO) String groupId,
            @Valid @RequestBody ResetOffsetsRequest solicitud,
            @AuthenticationPrincipal Jwt jwt) {
        ResetOffsetsResponse resultado = servicio.resetearOffsets(groupId, solicitud);
        log.warn("[KAFKA-ADMIN] {} reposicionó los offsets del grupo '{}' en '{}' (estrategia={}, valor={}): {}",
                UsuarioActual.de(jwt), groupId, solicitud.topico(), solicitud.estrategia(), solicitud.valor(),
                resultado.particiones());
        return resultado;
    }

    @DeleteMapping("/{groupId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void eliminar(
            @PathVariable @Pattern(regexp = ReglasNombre.PATRON_GRUPO, message = ReglasNombre.MENSAJE_GRUPO) String groupId,
            @AuthenticationPrincipal Jwt jwt) {
        servicio.eliminarConsumerGroup(groupId);
        log.warn("[KAFKA-ADMIN] {} eliminó el consumer group '{}'", UsuarioActual.de(jwt), groupId);
    }
}
