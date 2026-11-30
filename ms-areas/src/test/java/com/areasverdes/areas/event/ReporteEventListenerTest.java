package com.areasverdes.areas.event;

import com.areasverdes.areas.service.ReportesPendientesService;
import com.areasverdes.areas.service.ReportesPendientesService.Resultado;
import com.rabbitmq.client.Channel;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.io.IOException;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Despacho por routing key y confirmación MANUAL (unitario): cada camino hace EXACTAMENTE un basicAck o un
 * basicNack(requeue=false), salvo el error recuperable, que sube como excepción para el retry.
 * El comportamiento idempotente real está en ReportesPendientesIntegrationTest.
 */
@ExtendWith(MockitoExtension.class)
class ReporteEventListenerTest {

    private static final long TAG = 77L;

    @Mock
    private ReportesPendientesService reportesPendientesService;
    @Mock
    private Channel channel;

    private ReporteEventListener listener;

    @BeforeEach
    void setUp() {
        listener = new ReporteEventListener(reportesPendientesService, new ConfirmacionManual(3));
    }

    private static ReporteEvent evento(long reporteId, long areaId, String estado) {
        return new ReporteEvent(reporteId, areaId, "Plaza de Armas", "BASURA", estado, "ana@example.com", Instant.now());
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
    void reporteCreadoRegistraElPendienteYHaceAck() throws IOException {
        when(reportesPendientesService.registrarCreado(20L, 3L)).thenReturn(new Resultado(true, 1));

        listener.alRecibirEventoDeReporte(evento(20, 3, "PENDIENTE"), channel, TAG, "reporte.creado.basura");

        verify(reportesPendientesService).registrarCreado(20L, 3L);
        verify(reportesPendientesService, never()).registrarResuelto(any(), any());
        verificarSoloAck();
    }

    @Test
    void reporteResueltoQuitaElPendienteYHaceAck() throws IOException {
        when(reportesPendientesService.registrarResuelto(20L, 3L)).thenReturn(new Resultado(true, 0));

        listener.alRecibirEventoDeReporte(evento(20, 3, "RESUELTO"), channel, TAG, "reporte.resuelto.basura");

        verify(reportesPendientesService).registrarResuelto(20L, 3L);
        verify(reportesPendientesService, never()).registrarCreado(any(), any());
        verificarSoloAck();
    }

    @Test
    void unEventoDuplicadoSeIgnoraPeroSeConfirma() throws IOException {
        when(reportesPendientesService.registrarCreado(20L, 3L)).thenReturn(new Resultado(false, 1));

        listener.alRecibirEventoDeReporte(evento(20, 3, "PENDIENTE"), channel, TAG, "reporte.creado.basura");

        verificarSoloAck();
    }

    @Test
    void siElAreaNoExisteHaceNackSinReencolarYNoLanza() throws IOException {
        when(reportesPendientesService.registrarCreado(21L, 99L))
                .thenThrow(new EntityNotFoundException("Área verde no encontrada: 99"));

        listener.alRecibirEventoDeReporte(evento(21, 99, "PENDIENTE"), channel, TAG, "reporte.creado.basura");

        verificarSoloNackSinReencolar();
    }

    @Test
    void unaRoutingKeyInesperadaHaceNackSinTocarNada() throws IOException {
        listener.alRecibirEventoDeReporte(evento(22, 1, "PENDIENTE"), channel, TAG, "reporte.archivado.poda");

        verifyNoInteractions(reportesPendientesService);
        verificarSoloNackSinReencolar();
    }

    @Test
    void unEventoIncompletoHaceNackSinTocarNada() throws IOException {
        ReporteEvent sinArea = new ReporteEvent(23L, null, "Plaza", "BASURA", "PENDIENTE", "ana@example.com", Instant.now());

        listener.alRecibirEventoDeReporte(sinArea, channel, TAG, "reporte.creado.basura");

        verifyNoInteractions(reportesPendientesService);
        verificarSoloNackSinReencolar();
    }

    @Test
    void unMensajeSinCuerpoHaceNack() throws IOException {
        listener.alRecibirEventoDeReporte(null, channel, TAG, "reporte.creado.basura");

        verifyNoInteractions(reportesPendientesService);
        verificarSoloNackSinReencolar();
    }

    @Test
    void unErrorRecuperableSubeComoExcepcionSinAckNiNack() {
        when(reportesPendientesService.registrarCreado(24L, 3L)).thenThrow(new IllegalStateException("BD caída"));

        assertThatThrownBy(() -> listener.alRecibirEventoDeReporte(evento(24, 3, "PENDIENTE"), channel, TAG, "reporte.creado.basura"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("BD caída");

        // El retry del container volverá a invocar el listener; el nack final lo hace el recoverer.
        verifyNoInteractions(channel);
    }
}
