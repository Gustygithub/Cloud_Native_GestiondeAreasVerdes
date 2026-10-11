package com.areasverdes.areas.event;

import com.areasverdes.areas.entity.EstadoMantenimiento;
import com.areasverdes.areas.outbox.OutboxService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.mockito.Mockito.verify;

/** Los eventos de mantenimiento se escriben en el outbox con su routing key y su agregado. */
@ExtendWith(MockitoExtension.class)
class MantenimientoEventPublisherTest {

    @Mock
    private OutboxService outboxService;

    @InjectMocks
    private MantenimientoEventPublisher publisher;

    @Test
    void programadoVaAlOutboxConSuRoutingKeyYAgregado() {
        MantenimientoEvent evento = MantenimientoEvent.de(1L, 2L, List.of(10L), EstadoMantenimiento.PROGRAMADO);

        publisher.publicar(evento);

        verify(outboxService).registrar("areas.mantenimiento.exchange", "mantenimiento.programado", evento, "mantenimiento:1");
    }

    @Test
    void completadoVaAlOutboxConSuRoutingKeyYAgregado() {
        MantenimientoEvent evento = MantenimientoEvent.de(1L, 2L, List.of(10L), EstadoMantenimiento.COMPLETADO);

        publisher.publicar(evento);

        verify(outboxService).registrar("areas.mantenimiento.exchange", "mantenimiento.completado", evento, "mantenimiento:1");
    }
}
