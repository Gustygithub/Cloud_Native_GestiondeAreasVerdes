package com.areasverdes.reportes.auditoria;

import com.areasverdes.reportes.messaging.kafka.MantenimientoKafkaEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AuditoriaMantenimientoServiceTest {

    private static final Instant AHORA = Instant.parse("2026-11-07T12:00:00Z");

    @Mock
    private AuditoriaMantenimientoRepository repository;

    private AuditoriaMantenimientoService service;

    @BeforeEach
    void setUp() {
        service = new AuditoriaMantenimientoService(repository, Clock.fixed(AHORA, ZoneOffset.UTC));
    }

    private static MantenimientoKafkaEvent evento(String eventId) {
        return new MantenimientoKafkaEvent(eventId, "MANTENIMIENTO_PROGRAMADO", Instant.parse("2026-11-07T11:59:00Z"),
                1, "ms-areas", 7L, 3L, "Parque Bicentenario", LocalDate.of(2026, 11, 10), "Cuadrilla A",
                List.of(1L, 5L));
    }

    @Test
    void registraUnEventoNuevoConSusMetadatosKafka() {
        when(repository.existsByEventId("e-1")).thenReturn(false);

        assertThat(service.registrar(evento("e-1"), 2, 41L)).isTrue();

        ArgumentCaptor<AuditoriaMantenimiento> captor = ArgumentCaptor.forClass(AuditoriaMantenimiento.class);
        verify(repository).saveAndFlush(captor.capture());
        AuditoriaMantenimiento guardado = captor.getValue();
        assertThat(guardado.getEventId()).isEqualTo("e-1");
        assertThat(guardado.getTipo()).isEqualTo("MANTENIMIENTO_PROGRAMADO");
        assertThat(guardado.getMantenimientoId()).isEqualTo(7L);
        assertThat(guardado.getAreaVerdeId()).isEqualTo(3L);
        assertThat(guardado.getReporteIds()).isEqualTo("1,5");
        assertThat(guardado.getRecibidoEn()).isEqualTo(AHORA);
        assertThat(guardado.getPartition()).isEqualTo(2);
        assertThat(guardado.getOffset()).isEqualTo(41L);
    }

    @Test
    void unEventoYaAuditadoNoSeVuelveAGuardar() {
        when(repository.existsByEventId("e-1")).thenReturn(true);

        assertThat(service.registrar(evento("e-1"), 0, 1L)).isFalse();

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void laRestriccionUniqueEnCarreraSeTrataComoDuplicadoSinPropagar() {
        // Antes de guardar no existía; tras la violación sí (lo guardó otro consumidor en paralelo).
        when(repository.existsByEventId("e-2")).thenReturn(false, true);
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("uk_auditoria_mant_event_id"));

        assertThat(service.registrar(evento("e-2"), 0, 1L)).isFalse();
    }

    @Test
    void otraViolacionDeIntegridadNoSeConfundeConUnDuplicadoYSePropagaComoNoReintentable() {
        // El eventId sigue sin existir después del fallo: no es un duplicado (p. ej. una columna excedida).
        when(repository.existsByEventId("e-3")).thenReturn(false, false);
        when(repository.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("value too long"));

        assertThatThrownBy(() -> service.registrar(evento("e-3"), 0, 1L))
                .isInstanceOf(EventoNoAuditableException.class)
                .isInstanceOf(IllegalArgumentException.class)
                .hasCauseInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void reporteIdsNulosOVaciosSeGuardanComoTextoVacio() {
        assertThat(AuditoriaMantenimientoService.unirIds(null)).isEmpty();
        assertThat(AuditoriaMantenimientoService.unirIds(List.of())).isEmpty();
    }
}
