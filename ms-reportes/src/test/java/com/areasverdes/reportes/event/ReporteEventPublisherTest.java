package com.areasverdes.reportes.event;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.net.ConnectException;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class ReporteEventPublisherTest {

    @Mock
    private RabbitTemplate rabbitTemplate;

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
    void publicaEnElTopicExchangeConLaRoutingKeyDelEvento() {
        ReporteEvent e = evento("PODA", "PENDIENTE");

        publisher.publicar(e);

        verify(rabbitTemplate).convertAndSend("reportes.events", "reporte.creado.poda", e);
    }

    @Test
    void elRelayNoPropagaErroresDelBrokerTrasElCommit() {
        doThrow(new AmqpConnectException(new ConnectException("broker caído")))
                .when(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class));
        ReporteEventRelay relay = new ReporteEventRelay(publisher);

        assertThatCode(() -> relay.alConfirmarTransaccion(evento("BASURA", "PENDIENTE"))).doesNotThrowAnyException();
    }
}
