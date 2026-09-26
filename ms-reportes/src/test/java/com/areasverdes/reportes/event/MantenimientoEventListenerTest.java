package com.areasverdes.reportes.event;

import com.areasverdes.reportes.entity.Ciudadano;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.service.ReporteService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MantenimientoEventListenerTest {

    @Mock
    private ReporteService reporteService;

    @InjectMocks
    private MantenimientoEventListener listener;

    private static MantenimientoEvent evento(String estado, List<Long> reporteIds) {
        return new MantenimientoEvent(7L, 1L, reporteIds, estado, Instant.now());
    }

    @Test
    void programadoPoneLosReportesEnMantenimientoYAsociaElMantenimiento() {
        listener.actualizarReportes(evento("PROGRAMADO", List.of(10L, 11L)));

        verify(reporteService).cambiarEstadoLote(List.of(10L, 11L), EstadoReporte.EN_MANTENIMIENTO, 7L);
    }

    @Test
    void completadoMarcaLosReportesComoResueltos() {
        listener.actualizarReportes(evento("COMPLETADO", List.of(10L)));

        verify(reporteService).cambiarEstadoLote(List.of(10L), EstadoReporte.RESUELTO, null);
    }

    @Test
    void sinReportesAsociadosNoHaceNada() {
        listener.actualizarReportes(evento("PROGRAMADO", List.of()));

        verifyNoInteractions(reporteService);
    }

    @Test
    void estadoDesconocidoSeRechazaSinReencolarParaQueVayaALaDlq() {
        assertThatThrownBy(() -> listener.actualizarReportes(evento("CANCELADO", List.of(10L))))
                .isInstanceOf(AmqpRejectAndDontRequeueException.class);
        verify(reporteService, never()).cambiarEstadoLote(anyList(), any(), any());
    }

    @Test
    void notificaAlCiudadanoDeCadaReporteResuelto() {
        Reporte reporte = new Reporte();
        reporte.setId(10L);
        reporte.setCiudadano(new Ciudadano("Ana", "ana@correo.cl", null));
        when(reporteService.obtenerReportes(List.of(10L))).thenReturn(List.of(reporte));

        listener.notificarCiudadanos(evento("COMPLETADO", List.of(10L)));

        verify(reporteService).obtenerReportes(List.of(10L));
        verify(reporteService, never()).cambiarEstadoLote(anyList(), any(), any());
    }
}
