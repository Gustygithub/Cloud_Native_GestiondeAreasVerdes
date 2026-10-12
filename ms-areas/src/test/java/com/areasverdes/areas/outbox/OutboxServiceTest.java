package com.areasverdes.areas.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class OutboxServiceTest {

    @Mock private OutboxEventoRepository repository;
    @Mock private OutboxRelay relay;

    private OutboxService service;

    @BeforeEach
    void setUp() {
        service = new OutboxService(repository, relay, new ObjectMapper(),
                new OutboxProperties(true, true, 2000, 5000, 10, 60000, 7, 3600000, 60000));
    }

    @Test
    void laLimpiezaBorraLosEnviadosDeMasDeSieteDias() {
        when(repository.borrarEnviadosAntesDe(eq(EstadoOutbox.ENVIADO), any())).thenReturn(4);

        assertThat(service.limpiarEnviados()).isEqualTo(4);

        ArgumentCaptor<Instant> limite = ArgumentCaptor.forClass(Instant.class);
        verify(repository).borrarEnviadosAntesDe(eq(EstadoOutbox.ENVIADO), limite.capture());
        assertThat(Duration.between(limite.getValue(), Instant.now())).isBetween(Duration.ofDays(7).minusMinutes(1), Duration.ofDays(7).plusMinutes(1));
    }

    @Test
    void reintentarFallidosLosVuelveAPendienteYDisparaElRelay() {
        when(repository.reintentarFallidos()).thenReturn(2);

        assertThat(service.reintentarFallidos()).isEqualTo(2);
        verify(relay).solicitarEnvio();
    }

    @Test
    void sinFallidosNoDisparaElRelay() {
        when(repository.reintentarFallidos()).thenReturn(0);

        service.reintentarFallidos();

        verify(relay, never()).solicitarEnvio();
    }

    @Test
    void laAlertaSeRegistraUnaVezYLuegoLaRecuperacion(CapturedOutput salida) {
        OutboxMonitor monitor = new OutboxMonitor(service,
                new OutboxProperties(true, true, 2000, 5000, 10, 60000, 7, 3600000, 60000));
        when(repository.countByEstadoAndCreadoEnBefore(eq(EstadoOutbox.PENDIENTE), any())).thenReturn(2L, 2L, 0L);

        assertThat(monitor.revisar()).isEqualTo("[ALERTA] Outbox con 2 eventos pendientes hace más de 1 minuto");
        monitor.revisar(); // sigue igual: no se repite
        assertThat(monitor.revisar()).isNull();

        String log = salida.getOut();
        assertThat(log.split("\\[ALERTA\\] Outbox con 2", -1)).hasSize(2);
        assertThat(log).contains("[RECUPERADO] Outbox sin eventos pendientes antiguos");
    }

    @Test
    void elResumenIncluyeLosUltimosCincoEnviadosAunqueHayaPendientes() {
        OutboxEvento enviado = new OutboxEvento("ex", "rk.enviado", "{}", "com.Ejemplo", "agg:1");
        enviado.setId(8L);
        enviado.marcarEnviado();
        OutboxEvento pendiente = new OutboxEvento("ex", "rk.pendiente", "{}", "com.Ejemplo", "agg:2");
        pendiente.setId(9L);
        when(repository.findTop5ByEstadoOrderByEnviadoEnDesc(EstadoOutbox.ENVIADO)).thenReturn(java.util.List.of(enviado));
        when(repository.findTop20ByOrderByIdDesc()).thenReturn(java.util.List.of(pendiente));

        OutboxResumen resumen = service.resumen();

        assertThat(resumen.ultimosEnviados()).singleElement().satisfies(e -> {
            assertThat(e.id()).isEqualTo(8L);
            assertThat(e.estado()).isEqualTo("ENVIADO");
            assertThat(e.enviadoEn()).isNotNull();
        });
        assertThat(resumen.ultimos()).extracting(OutboxEventoDto::id).containsExactly(9L);
    }
}
