package com.areasverdes.metricas.simulador;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.dto.MantenimientoKafkaEvent;
import com.areasverdes.metricas.dto.ReporteKafkaEvent;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class GeneradorEventosSimuladosTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void generaEventosValidosDelContratoConKeyIgualAlArea() {
        GeneradorEventosSimulados generador = new GeneradorEventosSimulados(new Random(42),
                Clock.fixed(Instant.parse("2026-11-07T12:00:00Z"), ZoneOffset.UTC), 1_000_000L);

        for (int i = 0; i < 2_000; i++) {
            EventoSimulado evento = generador.siguiente();
            assertThat(validator.validate(evento.payload())).isEmpty();
            if (evento.payload() instanceof ReporteKafkaEvent reporte) {
                assertThat(evento.topico()).isEqualTo(KafkaTopicos.REPORTES_EVENTOS);
                assertThat(evento.key()).isEqualTo(String.valueOf(reporte.areaVerdeId()));
                assertThat(reporte.origen()).isEqualTo("simulador");
                // Áreas inexistentes en ms-areas: los eventos simulados no alteran estadísticas de áreas reales.
                assertThat(reporte.areaVerdeId()).isBetween(9001L, 9005L);
                assertThat(reporte.areaNombre()).startsWith("Área simulada ");
            } else {
                MantenimientoKafkaEvent mantenimiento = (MantenimientoKafkaEvent) evento.payload();
                assertThat(evento.topico()).isEqualTo(KafkaTopicos.MANTENIMIENTOS_EVENTOS);
                assertThat(evento.key()).isEqualTo(String.valueOf(mantenimiento.areaVerdeId()));
                assertThat(mantenimiento.reporteIds()).containsExactly(mantenimiento.mantenimientoId());
            }
        }
    }

    @Test
    void cadaReporteRecorreElCicloCompletoEnOrden() {
        GeneradorEventosSimulados generador = new GeneradorEventosSimulados(new Random(7),
                Clock.systemUTC(), 1L);
        Map<Long, List<String>> estadosPorReporte = new HashMap<>();
        for (int i = 0; i < 5_000; i++) {
            if (generador.siguiente().payload() instanceof ReporteKafkaEvent reporte) {
                estadosPorReporte.computeIfAbsent(reporte.reporteId(), id -> new ArrayList<>()).add(reporte.estadoNuevo());
            }
        }
        List<String> cicloCompleto = List.of("PENDIENTE", "EN_REVISION", "EN_MANTENIMIENTO", "RESUELTO");
        assertThat(estadosPorReporte.values()).allSatisfy(estados ->
                assertThat(cicloCompleto.subList(0, estados.size())).isEqualTo(estados));
        assertThat(estadosPorReporte.values()).anySatisfy(estados -> assertThat(estados).isEqualTo(cicloCompleto));
    }
}
