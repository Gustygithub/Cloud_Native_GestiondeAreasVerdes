package com.areasverdes.reportes.controller;

import com.areasverdes.reportes.client.ServicioNoDisponibleException;
import com.areasverdes.reportes.mensajeria.DlqNoEncontradaException;
import com.areasverdes.reportes.rpc.AreaNoDisponibleException;
import com.areasverdes.reportes.service.ReporteNotFoundException;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.amqp.AmqpException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Map;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 404: también cuando ?cola= de /api/admin/dlq no corresponde a ninguna DLQ administrada. */
    @ExceptionHandler({EntityNotFoundException.class, ReporteNotFoundException.class, DlqNoEncontradaException.class})
    public ResponseEntity<Map<String, Object>> notFound(RuntimeException ex) {
        return errorResponse(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    /** ms-areas no disponible (tras reintentos / circuito abierto). */
    @ExceptionHandler(ServicioNoDisponibleException.class)
    public ResponseEntity<Map<String, Object>> servicioNoDisponible(ServicioNoDisponibleException ex) {
        return errorResponse(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    /** El área existe pero no admite reportes (validación por RPC). */
    @ExceptionHandler(AreaNoDisponibleException.class)
    public ResponseEntity<Map<String, Object>> areaNoDisponible(AreaNoDisponibleException ex) {
        return errorResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    /** Broker RabbitMQ caído o inaccesible (endpoints de administración de mensajería). */
    @ExceptionHandler(AmqpException.class)
    public ResponseEntity<Map<String, Object>> brokerNoDisponible(AmqpException ex) {
        return errorResponse(HttpStatus.SERVICE_UNAVAILABLE, "El broker RabbitMQ no está disponible: " + ex.getMessage());
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Map<String, Object>> responseStatus(ResponseStatusException ex) {
        HttpStatus status = HttpStatus.valueOf(ex.getStatusCode().value());
        return errorResponse(status, ex.getReason() != null ? ex.getReason() : status.getReasonPhrase());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> validacion(MethodArgumentNotValidException ex) {
        String detalle = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining(", "));
        return errorResponse(HttpStatus.BAD_REQUEST, detalle);
    }

    private ResponseEntity<Map<String, Object>> errorResponse(HttpStatus status, String mensaje) {
        return ResponseEntity.status(status).body(Map.of(
                "timestamp", Instant.now().toString(),
                "status", status.value(),
                "error", status.getReasonPhrase(),
                "message", mensaje
        ));
    }
}
