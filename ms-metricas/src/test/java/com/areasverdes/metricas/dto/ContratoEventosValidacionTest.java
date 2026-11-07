package com.areasverdes.metricas.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/** Los valores enumerados y la versión de esquema del contrato se validan: fuera del contrato => DLT. */
class ContratoEventosValidacionTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private static final Instant T0 = Instant.parse("2026-11-07T12:00:00Z");

    private static ReporteKafkaEvent reporte(int version, String categoria, String anterior, String nuevo) {
        return new ReporteKafkaEvent("e1", ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, T0, version, "ms-reportes",
                1L, 1L, null, categoria, anterior, nuevo);
    }

    private Set<String> camposInvalidos(Object evento) {
        Set<ConstraintViolation<Object>> violaciones = validator.validate(evento);
        return violaciones.stream().map(v -> v.getPropertyPath().toString())
                .collect(java.util.stream.Collectors.toSet());
    }

    @Test
    void aceptaLosValoresDelContrato() {
        assertThat(camposInvalidos(reporte(1, "JUEGOS_DANADOS", "EN_REVISION", "RESUELTO"))).isEmpty();
        // estadoAnterior y categoria son opcionales.
        assertThat(camposInvalidos(reporte(1, null, null, "PENDIENTE"))).isEmpty();
    }

    @Test
    void rechazaEstadosCategoriasYVersionesFueraDelContrato() {
        assertThat(camposInvalidos(reporte(1, "PODA", "PENDIENTE", "CERRADO"))).containsExactly("estadoNuevo");
        assertThat(camposInvalidos(reporte(1, "XYZ", "PENDIENTE", "RESUELTO"))).containsExactly("categoria");
        assertThat(camposInvalidos(reporte(1, "PODA", "ABIERTO", "RESUELTO"))).containsExactly("estadoAnterior");
        assertThat(camposInvalidos(reporte(2, "PODA", "PENDIENTE", "RESUELTO"))).containsExactly("schemaVersion");
        assertThat(camposInvalidos(new MantenimientoKafkaEvent("e2", MantenimientoKafkaEvent.MANTENIMIENTO_INICIADO, T0,
                0, "ms-areas", 1L, 1L, null, null, null, List.of()))).containsExactly("schemaVersion");
    }
}
