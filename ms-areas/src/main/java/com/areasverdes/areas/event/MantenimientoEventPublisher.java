package com.areasverdes.areas.event;

import com.areasverdes.areas.config.RabbitNames;
import com.areasverdes.areas.outbox.OutboxService;
import org.springframework.stereotype.Component;

/**
 * Publica eventos de mantenimiento a través del Transactional Outbox: los guarda en la misma
 * transacción que el cambio de datos y OutboxRelay los envía al DirectExchange después del commit,
 * marcándolos ENVIADO solo cuando el broker confirma.
 */
@Component
public class MantenimientoEventPublisher {

    private final OutboxService outboxService;

    public MantenimientoEventPublisher(OutboxService outboxService) {
        this.outboxService = outboxService;
    }

    /** Debe llamarse dentro de una transacción (la del caso de uso). */
    public void publicar(MantenimientoEvent evento) {
        outboxService.registrar(RabbitNames.MANTENIMIENTO_EXCHANGE, evento.routingKey(), evento,
                "mantenimiento:" + evento.mantenimientoId());
    }
}
