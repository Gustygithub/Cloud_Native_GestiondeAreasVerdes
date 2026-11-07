package com.areasverdes.areas.service;

import com.areasverdes.areas.entity.EstadisticaArea;
import com.areasverdes.areas.entity.EventoProcesado;
import com.areasverdes.areas.messaging.kafka.ReporteKafkaEvent;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import com.areasverdes.areas.repository.EstadisticaAreaRepository;
import com.areasverdes.areas.repository.EventoProcesadoRepository;
import com.areasverdes.areas.service.EstadisticaAreaService.Resultado;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EstadisticaAreaServiceTest {

    @Mock private EstadisticaAreaRepository estadisticaAreaRepository;
    @Mock private EventoProcesadoRepository eventoProcesadoRepository;
    @Mock private AreaVerdeRepository areaVerdeRepository;

    @InjectMocks private EstadisticaAreaService service;

    private static ReporteKafkaEvent evento(String eventId, String tipo, Long areaId, String anterior, String nuevo) {
        return new ReporteKafkaEvent(eventId, tipo, Instant.parse("2026-11-01T10:00:00Z"), 1, "ms-reportes",
                99L, areaId, "Plaza", "PODA", anterior, nuevo);
    }

    @Test
    void reporteCreadoSumaUnRecibidoYRegistraElEvento() {
        when(eventoProcesadoRepository.existsById("e-1")).thenReturn(false);
        when(areaVerdeRepository.existsById(1L)).thenReturn(true);
        when(estadisticaAreaRepository.findById(1L)).thenReturn(Optional.empty());

        Resultado r = service.procesar(evento("e-1", ReporteKafkaEvent.REPORTE_CREADO, 1L, null, "PENDIENTE"));

        assertThat(r).isEqualTo(Resultado.APLICADO);
        ArgumentCaptor<EstadisticaArea> captor = ArgumentCaptor.forClass(EstadisticaArea.class);
        verify(estadisticaAreaRepository).save(captor.capture());
        assertThat(captor.getValue().getReportesRecibidosTotal()).isEqualTo(1);
        assertThat(captor.getValue().getReportesResueltosTotal()).isZero();
        assertThat(captor.getValue().getUltimoReporteEn()).isEqualTo(Instant.parse("2026-11-01T10:00:00Z"));
        assertThat(captor.getValue().getUltimoEventoId()).isEqualTo("e-1");
        verify(eventoProcesadoRepository).save(any(EventoProcesado.class));
    }

    @Test
    void elMismoEventIdDosVecesSeAplicaUnaSolaVez() {
        when(eventoProcesadoRepository.existsById("e-2")).thenReturn(true);

        Resultado r = service.procesar(evento("e-2", ReporteKafkaEvent.REPORTE_CREADO, 1L, null, "PENDIENTE"));

        assertThat(r).isEqualTo(Resultado.DUPLICADO);
        verify(estadisticaAreaRepository, never()).save(any());
        verify(eventoProcesadoRepository, never()).save(any());
    }

    @Test
    void areaInexistenteSeConfirmaSinEstadistica() {
        when(eventoProcesadoRepository.existsById("e-3")).thenReturn(false);
        when(areaVerdeRepository.existsById(999L)).thenReturn(false);

        Resultado r = service.procesar(evento("e-3", ReporteKafkaEvent.REPORTE_CREADO, 999L, null, "PENDIENTE"));

        assertThat(r).isEqualTo(Resultado.AREA_INEXISTENTE);
        verify(estadisticaAreaRepository, never()).save(any());
        // No deja fila de idempotencia: evento_procesado no se llena con áreas que no existen.
        verify(eventoProcesadoRepository, never()).save(any());
    }

    @Test
    void eventoDelSimuladorSeIgnoraSinTocarLaBd() {
        ReporteKafkaEvent simulado = new ReporteKafkaEvent("sim-1", ReporteKafkaEvent.REPORTE_CREADO,
                Instant.parse("2026-11-01T10:00:00Z"), 1, "simulador", 77L, 9001L, "Área simulada", "PODA",
                null, "PENDIENTE");

        Resultado r = service.procesar(simulado);

        assertThat(r).isEqualTo(Resultado.IGNORADO_SIMULADOR);
        verifyNoInteractions(eventoProcesadoRepository, areaVerdeRepository, estadisticaAreaRepository);
    }

    @Test
    void origenSimuladorSeReconoceSinImportarMayusculasNiEspacios() {
        ReporteKafkaEvent simulado = new ReporteKafkaEvent("sim-2", ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO,
                Instant.parse("2026-11-01T10:00:00Z"), 1, " Simulador ", 77L, 1L, "Plaza", "PODA",
                "EN_MANTENIMIENTO", "RESUELTO");

        assertThat(service.procesar(simulado)).isEqualTo(Resultado.IGNORADO_SIMULADOR);
        verifyNoInteractions(eventoProcesadoRepository, areaVerdeRepository, estadisticaAreaRepository);
    }

    @Test
    void origenNuloNoSeConsideraSimulador() {
        ReporteKafkaEvent sinOrigen = new ReporteKafkaEvent("e-7", ReporteKafkaEvent.REPORTE_CREADO,
                Instant.parse("2026-11-01T10:00:00Z"), 1, null, 99L, 1L, "Plaza", "PODA", null, "PENDIENTE");
        when(eventoProcesadoRepository.existsById("e-7")).thenReturn(false);
        when(areaVerdeRepository.existsById(1L)).thenReturn(true);
        when(estadisticaAreaRepository.findById(1L)).thenReturn(Optional.empty());

        assertThat(service.procesar(sinOrigen)).isEqualTo(Resultado.APLICADO);
        verify(eventoProcesadoRepository).save(any(EventoProcesado.class));
    }

    @Test
    void cambioDeEstadoAResueltoSumaUnResuelto() {
        EstadisticaArea existente = new EstadisticaArea(1L);
        existente.registrarRecibido(Instant.parse("2026-10-01T00:00:00Z"));
        when(eventoProcesadoRepository.existsById("e-4")).thenReturn(false);
        when(areaVerdeRepository.existsById(1L)).thenReturn(true);
        when(estadisticaAreaRepository.findById(1L)).thenReturn(Optional.of(existente));

        Resultado r = service.procesar(evento("e-4", ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, 1L, "EN_MANTENIMIENTO", "RESUELTO"));

        assertThat(r).isEqualTo(Resultado.APLICADO);
        assertThat(existente.getReportesRecibidosTotal()).isEqualTo(1);
        assertThat(existente.getReportesResueltosTotal()).isEqualTo(1);
    }

    @Test
    void cambioDeEstadoQueNoEsResolucionNoAlteraTotales() {
        EstadisticaArea existente = new EstadisticaArea(1L);
        when(eventoProcesadoRepository.existsById("e-5")).thenReturn(false);
        when(areaVerdeRepository.existsById(1L)).thenReturn(true);
        when(estadisticaAreaRepository.findById(1L)).thenReturn(Optional.of(existente));

        Resultado r = service.procesar(evento("e-5", ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, 1L, "PENDIENTE", "EN_REVISION"));

        assertThat(r).isEqualTo(Resultado.SIN_CAMBIOS);
        assertThat(existente.getReportesResueltosTotal()).isZero();
        assertThat(existente.getUltimoEventoId()).isEqualTo("e-5");
    }

    @Test
    void tipoDesconocidoEsNoReintentable() {
        when(eventoProcesadoRepository.existsById("e-6")).thenReturn(false);

        assertThatThrownBy(() -> service.procesar(evento("e-6", "REPORTE_BORRADO", 1L, null, "X")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(eventoProcesadoRepository, never()).save(any());
    }
}
