package com.areasverdes.reportes.event;

import com.areasverdes.reportes.entity.Ciudadano;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.mensajeria.ConfirmacionManual;
import com.areasverdes.reportes.mensajeria.SimuladorFalla;
import com.areasverdes.reportes.service.ReporteService;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Confirmación MANUAL: cada camino termina en EXACTAMENTE un basicAck o un basicNack(requeue=false),
 * salvo el error recuperable, que sube como excepción (sin ack ni nack) para que lo tome el retry.
 */
@ExtendWith(MockitoExtension.class)
class MantenimientoEventListenerTest {

    private static final long TAG = 42L;

    @Mock
    private ReporteService reporteService;
    @Mock
    private Channel channel;

    private SimuladorFalla simuladorFalla;
    private MantenimientoEventListener listener;

    @BeforeEach
    void setUp() {
        simuladorFalla = new SimuladorFalla();
        listener = new MantenimientoEventListener(reporteService, new ConfirmacionManual(3), Optional.of(simuladorFalla));
    }

    private static MantenimientoEvent evento(String estado, List<Long> reporteIds) {
        return new MantenimientoEvent(7L, 1L, reporteIds, estado, Instant.now());
    }

    private void verificarSoloAck() throws IOException {
        verify(channel).basicAck(TAG, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    private void verificarSoloNackSinReencolar() throws IOException {
        verify(channel).basicNack(TAG, false, false);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }

    @Test
    void programadoPoneLosReportesEnMantenimientoYHaceAck() throws IOException {
        listener.actualizarReportes(evento("PROGRAMADO", List.of(10L, 11L)), channel, TAG);

        verify(reporteService).cambiarEstadoLote(List.of(10L, 11L), EstadoReporte.EN_MANTENIMIENTO, 7L);
        verificarSoloAck();
    }

    @Test
    void completadoMarcaLosReportesComoResueltosYHaceAck() throws IOException {
        listener.actualizarReportes(evento("COMPLETADO", List.of(10L)), channel, TAG);

        verify(reporteService).cambiarEstadoLote(List.of(10L), EstadoReporte.RESUELTO, null);
        verificarSoloAck();
    }

    @Test
    void sinReportesAsociadosNoHaceNadaPeroConfirmaElMensaje() throws IOException {
        listener.actualizarReportes(evento("PROGRAMADO", List.of()), channel, TAG);

        verifyNoInteractions(reporteService);
        verificarSoloAck();
    }

    @Test
    void estadoDesconocidoHaceNackSinReencolarYNoLanza() throws IOException {
        listener.actualizarReportes(evento("CANCELADO", List.of(10L)), channel, TAG);

        verify(reporteService, never()).cambiarEstadoLote(anyList(), any(), any());
        verificarSoloNackSinReencolar();
    }

    @Test
    void mensajeSinCuerpoHaceNackSinReencolar() throws IOException {
        listener.actualizarReportes(null, channel, TAG);

        verifyNoInteractions(reporteService);
        verificarSoloNackSinReencolar();
    }

    @Test
    void unErrorRecuperableSubeComoExcepcionSinAckNiNack() throws IOException {
        when(reporteService.cambiarEstadoLote(anyList(), any(), any())).thenThrow(new IllegalStateException("BD caída"));

        assertThatThrownBy(() -> listener.actualizarReportes(evento("PROGRAMADO", List.of(10L)), channel, TAG))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("BD caída");

        // El retry del container volverá a invocar el listener; el nack final lo hace el recoverer.
        verifyNoInteractions(channel);
    }

    @Test
    void notificaAlCiudadanoDeCadaReporteResueltoYHaceAck() throws IOException {
        Reporte reporte = new Reporte();
        reporte.setId(10L);
        reporte.setCiudadano(new Ciudadano("Ana", "ana@correo.cl", null));
        when(reporteService.obtenerReportes(List.of(10L))).thenReturn(List.of(reporte));

        listener.notificarCiudadanos(evento("COMPLETADO", List.of(10L)), channel, TAG);

        verify(reporteService).obtenerReportes(List.of(10L));
        verify(reporteService, never()).cambiarEstadoLote(anyList(), any(), any());
        verificarSoloAck();
    }

    @Test
    void notificacionSinCuerpoHaceNack() throws IOException {
        listener.notificarCiudadanos(null, channel, TAG);

        verifyNoInteractions(reporteService);
        verificarSoloNackSinReencolar();
    }

    @Test
    void siFallaLaNotificacionLaExcepcionSubeAlRetry() {
        when(reporteService.obtenerReportes(anyList())).thenThrow(new IllegalStateException("BD caída"));

        assertThatThrownBy(() -> listener.notificarCiudadanos(evento("COMPLETADO", List.of(10L)), channel, TAG))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(channel);
    }

    @Test
    void conLaFallaSimuladaActivaLanzaAntesDeProcesarYSinTocarElCanal() {
        simuladorFalla.setActivo(true);

        assertThatThrownBy(() -> listener.actualizarReportes(evento("PROGRAMADO", List.of(10L)), channel, TAG))
                .isInstanceOf(SimuladorFalla.FallaSimuladaException.class)
                .hasMessage("Falla simulada: base de datos no disponible");
        verifyNoInteractions(reporteService, channel);
    }

    @Test
    void alDesactivarLaFallaElMismoEventoSeProcesaBienYSeConfirma() throws IOException {
        simuladorFalla.setActivo(true);
        assertThatThrownBy(() -> listener.actualizarReportes(evento("PROGRAMADO", List.of(10L)), channel, TAG));

        simuladorFalla.setActivo(false);
        listener.actualizarReportes(evento("PROGRAMADO", List.of(10L)), channel, TAG);

        verify(reporteService).cambiarEstadoLote(List.of(10L), EstadoReporte.EN_MANTENIMIENTO, 7L);
        verificarSoloAck();
    }

    @Test
    void sinSimuladorComoEnProdProcesaNormalmente() throws IOException {
        MantenimientoEventListener enProd = new MantenimientoEventListener(reporteService, new ConfirmacionManual(3), Optional.empty());

        enProd.actualizarReportes(evento("COMPLETADO", List.of(10L)), channel, TAG);

        verify(reporteService).cambiarEstadoLote(List.of(10L), EstadoReporte.RESUELTO, null);
        verificarSoloAck();
    }
}
