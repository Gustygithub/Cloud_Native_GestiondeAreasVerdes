package com.areasverdes.reportes.messaging.kafka;

import com.areasverdes.reportes.auditoria.AuditoriaMantenimientoService;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Unitario del consumidor de auditoría: filtro de eventos del simulador de ms-metricas. */
@ExtendWith(OutputCaptureExtension.class)
class MantenimientoKafkaListenerTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private static final Validator VALIDATOR = FACTORY.getValidator();

    private AuditoriaMantenimientoService auditoriaService;
    private MantenimientoKafkaListener listener;

    @AfterAll
    static void cerrar() {
        FACTORY.close();
    }

    @BeforeEach
    void setUp() {
        auditoriaService = mock(AuditoriaMantenimientoService.class);
        listener = new MantenimientoKafkaListener(auditoriaService, VALIDATOR);
    }

    private static MantenimientoKafkaEvent evento(String eventId, String origen, long areaVerdeId, String tipo) {
        return new MantenimientoKafkaEvent(eventId, tipo, Instant.parse("2026-11-07T10:15:30Z"), 1, origen,
                501L, areaVerdeId, "Área simulada", LocalDate.parse("2026-11-10"), "Cuadrilla S", List.of(1L));
    }

    private static ConsumerRecord<String, MantenimientoKafkaEvent> registro(MantenimientoKafkaEvent evento) {
        return new ConsumerRecord<>(KafkaTopics.MANTENIMIENTOS_EVENTOS, 2, 41L,
                String.valueOf(evento.areaVerdeId()), evento);
    }

    @Test
    void eventoDelSimuladorSeIgnoraSinPersistirYConLogInfo(CapturedOutput salida) {
        MantenimientoKafkaEvent simulado = evento("sim-evt-1", "simulador", 9003L, "MANTENIMIENTO_INICIADO");

        assertThatNoException().isThrownBy(() -> listener.recibir(registro(simulado)));

        verify(auditoriaService, never()).registrar(any(), anyInt(), anyLong());
        assertThat(salida.getOut()).contains("INFO").contains("ignora evento simulado").contains("sim-evt-1");
    }

    @Test
    void elOrigenSimuladorSeReconoceSinImportarMayusculasNiEspacios() {
        assertThat(evento("e", " Simulador ", 9001L, "MANTENIMIENTO_PROGRAMADO").esSimulado()).isTrue();
        assertThat(evento("e", "ms-areas", 9001L, "MANTENIMIENTO_PROGRAMADO").esSimulado()).isFalse();
        assertThat(evento("e", null, 9001L, "MANTENIMIENTO_PROGRAMADO").esSimulado()).isFalse();
    }

    @Test
    void eventoRealSeRegistraEnAuditoria() {
        MantenimientoKafkaEvent real = evento("real-evt-1", "ms-areas", 3L, "MANTENIMIENTO_PROGRAMADO");

        listener.recibir(registro(real));

        verify(auditoriaService).registrar(real, 2, 41L);
    }

    @Test
    void eventoRealInvalidoSigueLanzandoExcepcionParaElDlt() {
        MantenimientoKafkaEvent invalido = evento("real-evt-2", "ms-areas", 3L, "MANTENIMIENTO_CANCELADO");

        assertThatThrownBy(() -> listener.recibir(registro(invalido)))
                .isInstanceOf(ConstraintViolationException.class);
        verify(auditoriaService, never()).registrar(any(), anyInt(), anyLong());
    }
}
