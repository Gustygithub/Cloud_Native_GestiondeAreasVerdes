package com.areasverdes.metricas.messaging.kafka;

import com.areasverdes.metricas.exception.EventoInvalidoException;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validator;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Valida el payload de un evento de Kafka con jakarta.validation ANTES de procesarlo. Un evento
 * inválido lanza ConstraintViolationException, registrada como no reintentable: va directo al DLT.
 */
@Component
public class ValidadorEventos {

    private final Validator validator;

    public ValidadorEventos(Validator validator) {
        this.validator = validator;
    }

    public <T> T validar(T evento) {
        if (evento == null) {
            throw new EventoInvalidoException("El mensaje no tiene contenido (valor nulo)");
        }
        Set<ConstraintViolation<T>> violaciones = validator.validate(evento);
        if (!violaciones.isEmpty()) {
            String detalle = violaciones.stream()
                    .sorted(Comparator.comparing(v -> v.getPropertyPath().toString()))
                    .map(v -> v.getPropertyPath() + ": " + v.getMessage())
                    .collect(Collectors.joining(", "));
            throw new ConstraintViolationException("Evento inválido según el contrato: " + detalle, violaciones);
        }
        return evento;
    }
}
