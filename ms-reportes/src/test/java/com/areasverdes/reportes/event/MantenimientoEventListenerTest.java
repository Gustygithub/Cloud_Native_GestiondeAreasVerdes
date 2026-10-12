package com.areasverdes.reportes.event;

import com.areasverdes.reportes.entity.Ciudadano;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.mensajeria.SimuladorFalla;
import com.areasverdes.reportes.service.ReporteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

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

    private SimuladorFalla simuladorFalla;
    private MantenimientoEventListener listener;

    @BeforeEach
    void setUp() {
        simuladorFalla = new SimuladorFalla();
        listener = new MantenimientoEventListener(reporteService, Optional.of(simuladorFalla));
    }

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

    @Test
    void conLaFallaSimuladaActivaLanzaAntesDeProcesar() {
        simuladorFalla.setActivo(true);

        assertThatThrownBy(() -> listener.actualizarReportes(evento("PROGRAMADO", List.of(10L))))
                .isInstanceOf(SimuladorFalla.FallaSimuladaException.class)
                .hasMessage("Falla simulada: base de datos no disponible");
        verifyNoInteractions(reporteService);
    }

    @Test
    void alDesactivarLaFallaElMismoEventoSeProcesaBien() {
        simuladorFalla.setActivo(true);
        assertThatThrownBy(() -> listener.actualizarReportes(evento("PROGRAMADO", List.of(10L))));

        simuladorFalla.setActivo(false);
        listener.actualizarReportes(evento("PROGRAMADO", List.of(10L)));

        verify(reporteService).cambiarEstadoLote(List.of(10L), EstadoReporte.EN_MANTENIMIENTO, 7L);
    }

    @Test
    void sinSimuladorComoEnProdProcesaNormalmente() {
        MantenimientoEventListener enProd = new MantenimientoEventListener(reporteService, Optional.empty());

        enProd.actualizarReportes(evento("COMPLETADO", List.of(10L)));

        verify(reporteService).cambiarEstadoLote(List.of(10L), EstadoReporte.RESUELTO, null);
    }
}
