package com.areasverdes.metricas.controller;

import com.areasverdes.metricas.exception.ConflictoSimuladorException;
import com.areasverdes.metricas.exception.KafkaDeshabilitadoException;
import com.areasverdes.metricas.exception.SolicitudInvalidaException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.time.Instant;
import java.util.Map;

/** Mismo formato de error que el resto de los microservicios: timestamp, status, error y message. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(SolicitudInvalidaException.class)
    public ResponseEntity<Map<String, Object>> solicitudInvalida(SolicitudInvalidaException ex) {
        return errorResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    /** El simulador ya está corriendo. */
    @ExceptionHandler(ConflictoSimuladorException.class)
    public ResponseEntity<Map<String, Object>> conflicto(ConflictoSimuladorException ex) {
        return errorResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    /** app.kafka.habilitado=false: no se publica en Kafka. */
    @ExceptionHandler(KafkaDeshabilitadoException.class)
    public ResponseEntity<Map<String, Object>> kafkaDeshabilitado(KafkaDeshabilitadoException ex) {
        return errorResponse(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, Object>> parametroFaltante(MissingServletRequestParameterException ex) {
        return errorResponse(HttpStatus.BAD_REQUEST, ex.getParameterName() + ": el parámetro es obligatorio");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> tipoIncorrecto(MethodArgumentTypeMismatchException ex) {
        return errorResponse(HttpStatus.BAD_REQUEST, ex.getName() + ": valor no válido '" + ex.getValue() + "'");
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
