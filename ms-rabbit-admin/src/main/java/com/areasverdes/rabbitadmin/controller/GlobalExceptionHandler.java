package com.areasverdes.rabbitadmin.controller;

import com.areasverdes.rabbitadmin.exception.BrokerNoDisponibleException;
import com.areasverdes.rabbitadmin.exception.ConflictoRabbitException;
import com.areasverdes.rabbitadmin.exception.RecursoNoEncontradoException;
import com.areasverdes.rabbitadmin.exception.SolicitudInvalidaException;
import com.fasterxml.jackson.databind.exc.InvalidFormatException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/** Mismo formato de error que ms-reportes: timestamp, status, error y message. */
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(RecursoNoEncontradoException.class)
    public ResponseEntity<Map<String, Object>> noEncontrado(RecursoNoEncontradoException ex) {
        return errorResponse(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    /** Ya existe con otros argumentos (PRECONDITION_FAILED) y recursos protegidos. */
    @ExceptionHandler(ConflictoRabbitException.class)
    public ResponseEntity<Map<String, Object>> conflicto(ConflictoRabbitException ex) {
        return errorResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(SolicitudInvalidaException.class)
    public ResponseEntity<Map<String, Object>> solicitudInvalida(SolicitudInvalidaException ex) {
        return errorResponse(HttpStatus.BAD_REQUEST, ex.getMessage());
    }

    /** Broker RabbitMQ caído, o su API de gestión inaccesible / con credenciales rechazadas. */
    @ExceptionHandler(BrokerNoDisponibleException.class)
    public ResponseEntity<Map<String, Object>> brokerNoDisponible(BrokerNoDisponibleException ex) {
        return errorResponse(HttpStatus.SERVICE_UNAVAILABLE, ex.getMessage());
    }

    /** Errores de Bean Validation sobre el body (@Valid). */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> validacionBody(MethodArgumentNotValidException ex) {
        String detalle = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .collect(Collectors.joining(", "));
        return errorResponse(HttpStatus.BAD_REQUEST, detalle);
    }

    /** Errores de Bean Validation sobre path variables y query params. */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<Map<String, Object>> validacionParametros(HandlerMethodValidationException ex) {
        String detalle = ex.getAllValidationResults().stream()
                .flatMap(resultado -> resultado.getResolvableErrors().stream()
                        .map(error -> nombreParametro(resultado) + ": " + error.getDefaultMessage()))
                .collect(Collectors.joining(", "));
        return errorResponse(HttpStatus.BAD_REQUEST, detalle);
    }

    /** JSON mal formado o con un valor fuera del enum (type, etc.). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> cuerpoIlegible(HttpMessageNotReadableException ex) {
        if (ex.getCause() instanceof InvalidFormatException formato && formato.getTargetType() != null
                && formato.getTargetType().isEnum()) {
            String campo = formato.getPath().isEmpty() ? "valor" : formato.getPath().get(formato.getPath().size() - 1).getFieldName();
            String validos = Arrays.stream(formato.getTargetType().getEnumConstants())
                    .map(constante -> ((Enum<?>) constante).name().toLowerCase())
                    .collect(Collectors.joining(", "));
            return errorResponse(HttpStatus.BAD_REQUEST,
                    campo + ": valor no permitido '" + formato.getValue() + "' (valores válidos: " + validos + ")");
        }
        return errorResponse(HttpStatus.BAD_REQUEST, "El cuerpo de la solicitud no es un JSON válido");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, Object>> parametroFaltante(MissingServletRequestParameterException ex) {
        return errorResponse(HttpStatus.BAD_REQUEST, ex.getParameterName() + ": el parámetro es obligatorio");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> tipoIncorrecto(MethodArgumentTypeMismatchException ex) {
        return errorResponse(HttpStatus.BAD_REQUEST, ex.getName() + ": valor no válido '" + ex.getValue() + "'");
    }

    private static String nombreParametro(ParameterValidationResult resultado) {
        String nombre = resultado.getMethodParameter().getParameterName();
        return nombre != null ? nombre : "parámetro";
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
