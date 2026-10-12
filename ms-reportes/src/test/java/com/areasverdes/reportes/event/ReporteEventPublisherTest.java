package com.areasverdes.reportes.event;

import com.areasverdes.reportes.outbox.OutboxService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ReporteEventPublisherTest {

    @Mock
    private OutboxService outboxService;

    @InjectMocks
    private ReporteEventPublisher publisher;

    private static ReporteEvent evento(String categoria, String estado) {
        return new ReporteEvent(3L, 1L, "Plaza de Armas", categoria, estado, "ana@example.com", Instant.now());
    }

    @ParameterizedTest(name = "{0} en estado {1} → {2}")
    @CsvSource({
            "PODA,           PENDIENTE, reporte.creado.poda",
            "BASURA,         PENDIENTE, reporte.creado.basura",
            "JUEGOS_DANADOS, PENDIENTE, reporte.creado.juegos_danados",
            "PODA,           RESUELTO,  reporte.resuelto.poda",
            "ILUMINACION,    RESUELTO,  reporte.resuelto.iluminacion"
    })
    void laRoutingKeyDependeDeLaCategoriaYDelEstado(String categoria, String estado, String esperada) {
        assertThat(evento(categoria, estado).routingKey()).isEqualTo(esperada);
    }

    @Test
    void vaAlOutboxConElTopicExchangeLaRoutingKeyYElAgregado() {
        ReporteEvent e = evento("PODA", "PENDIENTE");

        publisher.publicar(e);

        verify(outboxService).registrar("reportes.events", "reporte.creado.poda", e, "reporte:3");
    }
}
