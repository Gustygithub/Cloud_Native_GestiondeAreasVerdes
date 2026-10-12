package com.areasverdes.areas.event;

import com.areasverdes.areas.service.ReportesPendientesService;
import com.areasverdes.areas.service.ReportesPendientesService.Resultado;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Despacho por routing key (unitario). El comportamiento idempotente real está en ReportesPendientesIntegrationTest. */
@ExtendWith(MockitoExtension.class)
class ReporteEventListenerTest {

    @Mock
    private ReportesPendientesService reportesPendientesService;

    @InjectMocks
    private ReporteEventListener listener;

    private static ReporteEvent evento(long reporteId, long areaId, String estado) {
        return new ReporteEvent(reporteId, areaId, "Plaza de Armas", "BASURA", estado, "ana@example.com", Instant.now());
    }

    @Test
    void reporteCreadoRegistraElPendiente() {
        when(reportesPendientesService.registrarCreado(20L, 3L)).thenReturn(new Resultado(true, 1));

        listener.alRecibirEventoDeReporte(evento(20, 3, "PENDIENTE"), "reporte.creado.basura");

        verify(reportesPendientesService).registrarCreado(20L, 3L);
        verify(reportesPendientesService, never()).registrarResuelto(any(), any());
    }

    @Test
    void reporteResueltoQuitaElPendiente() {
        when(reportesPendientesService.registrarResuelto(20L, 3L)).thenReturn(new Resultado(true, 0));

        listener.alRecibirEventoDeReporte(evento(20, 3, "RESUELTO"), "reporte.resuelto.basura");

        verify(reportesPendientesService).registrarResuelto(20L, 3L);
        verify(reportesPendientesService, never()).registrarCreado(any(), any());
    }

    @Test
    void siElAreaNoExisteSeRechazaSinReencolarParaQueVayaALaDlq() {
        when(reportesPendientesService.registrarCreado(21L, 99L))
                .thenThrow(new EntityNotFoundException("Área verde no encontrada: 99"));

        assertThatThrownBy(() -> listener.alRecibirEventoDeReporte(evento(21, 99, "PENDIENTE"), "reporte.creado.basura"))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class)
                .hasMessageContaining("Reporte #21");
    }

    @Test
    void unaRoutingKeyInesperadaSeRechazaSinTocarNada() {
        assertThatThrownBy(() -> listener.alRecibirEventoDeReporte(evento(22, 1, "PENDIENTE"), "reporte.archivado.poda"))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verifyNoInteractions(reportesPendientesService);
    }
}
