package com.areasverdes.areas.event;

import com.areasverdes.areas.entity.EstadoMantenimiento;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.net.ConnectException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class MantenimientoEventPublisherTest {

    @Mock
    private RabbitTemplate rabbitTemplate;

    @InjectMocks
    private MantenimientoEventPublisher publisher;

    @Test
    void publicaProgramadoEnElExchangeConSuRoutingKey() {
        MantenimientoEvent evento = MantenimientoEvent.de(1L, 2L, List.of(10L), EstadoMantenimiento.PROGRAMADO);

        publisher.publicar(evento);

        verify(rabbitTemplate).convertAndSend("areas.mantenimiento.exchange", "mantenimiento.programado", evento);
    }

    @Test
    void publicaCompletadoEnElExchangeConSuRoutingKey() {
        MantenimientoEvent evento = MantenimientoEvent.de(1L, 2L, List.of(10L), EstadoMantenimiento.COMPLETADO);

        publisher.publicar(evento);

        verify(rabbitTemplate).convertAndSend("areas.mantenimiento.exchange", "mantenimiento.completado", evento);
    }

    @Test
    void elRelayNoPropagaErroresDelBrokerTrasElCommit() {
        doThrow(new AmqpConnectException(new ConnectException("broker caído")))
                .when(rabbitTemplate).convertAndSend(anyString(), anyString(), any(Object.class));
        MantenimientoEventRelay relay = new MantenimientoEventRelay(publisher);
        MantenimientoEvent evento = MantenimientoEvent.de(1L, 2L, List.of(10L), EstadoMantenimiento.COMPLETADO);

        assertThatCode(() -> relay.alConfirmarTransaccion(evento)).doesNotThrowAnyException();
    }
}
