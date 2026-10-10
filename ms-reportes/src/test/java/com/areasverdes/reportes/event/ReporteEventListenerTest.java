package com.areasverdes.reportes.event;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@ExtendWith(OutputCaptureExtension.class)
class ReporteEventListenerTest {

    private final ReporteEventListener listener = new ReporteEventListener();

    private static ReporteEvent evento(long id, String categoria, String estado) {
        return new ReporteEvent(id, 2L, "Parque Bicentenario", categoria, estado, "ana@example.com", Instant.now());
    }

    @Test
    void laCuadrillaDePodaRegistraElReporteNuevoConSuArea(CapturedOutput salida) {
        listener.avisarCuadrillaPoda(evento(12, "PODA", "PENDIENTE"));

        assertThat(salida.getOut()).contains("[CUADRILLA PODA] Nuevo reporte #12 en Parque Bicentenario");
    }

    @Test
    void laAuditoriaRegistraLaRoutingKeyRecibida(CapturedOutput salida) {
        listener.auditar(evento(12, "PODA", "RESUELTO"), "reporte.resuelto.poda");

        assertThat(salida.getOut()).contains("[AUDITORÍA] reporte.resuelto.poda reporte #12");
    }
}
