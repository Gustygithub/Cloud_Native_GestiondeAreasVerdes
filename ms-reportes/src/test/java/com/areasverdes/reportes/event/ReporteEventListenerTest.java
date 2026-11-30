package com.areasverdes.reportes.event;

import com.areasverdes.reportes.mensajeria.ConfirmacionManual;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.io.IOException;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class ReporteEventListenerTest {

    private static final long TAG = 9L;

    @Mock
    private Channel channel;

    private final ReporteEventListener listener = new ReporteEventListener(new ConfirmacionManual(3));

    private static ReporteEvent evento(long id, String categoria, String estado) {
        return new ReporteEvent(id, 2L, "Parque Bicentenario", categoria, estado, "ana@example.com", Instant.now());
    }

    @Test
    void laCuadrillaDePodaRegistraElReporteNuevoConSuAreaYHaceAck(CapturedOutput salida) throws IOException {
        listener.avisarCuadrillaPoda(evento(12, "PODA", "PENDIENTE"), channel, TAG);

        assertThat(salida.getOut()).contains("[CUADRILLA PODA] Nuevo reporte #12 en Parque Bicentenario");
        verify(channel).basicAck(TAG, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    void laAuditoriaRegistraLaRoutingKeyRecibidaYHaceAck(CapturedOutput salida) throws IOException {
        listener.auditar(evento(12, "PODA", "RESUELTO"), channel, TAG, "reporte.resuelto.poda");

        assertThat(salida.getOut()).contains("[AUDITORÍA] reporte.resuelto.poda reporte #12");
        verify(channel).basicAck(TAG, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
    }

    @Test
    void unEventoSinReporteIdHaceNackSinReencolarEnAmbosSuscriptores() throws IOException {
        ReporteEvent sinId = new ReporteEvent(null, 2L, "Parque", "PODA", "PENDIENTE", "ana@example.com", Instant.now());

        listener.avisarCuadrillaPoda(sinId, channel, 1L);
        listener.auditar(null, channel, 2L, "reporte.creado.poda");

        verify(channel).basicNack(1L, false, false);
        verify(channel).basicNack(2L, false, false);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
    }
}
