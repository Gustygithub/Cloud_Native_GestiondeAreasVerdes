package com.areasverdes.areas.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Puente entre el evento de dominio (in-process) y RabbitMQ. Solo actúa cuando la
 * transacción de MantenimientoService CONFIRMÓ: si hubo rollback, no se publica nada,
 * así ms-reportes nunca se entera de un mantenimiento que no existe.
 */
@Component
public class MantenimientoEventRelay {

    private static final Logger log = LoggerFactory.getLogger(MantenimientoEventRelay.class);

    private final MantenimientoEventPublisher publisher;

    public MantenimientoEventRelay(MantenimientoEventPublisher publisher) {
        this.publisher = publisher;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void alConfirmarTransaccion(MantenimientoEvent evento) {
        try {
            publisher.publicar(evento);
        } catch (AmqpException e) {
            // La transacción ya confirmó: no se puede deshacer. Se registra para reproceso manual.
            log.error("[RabbitMQ] No se pudo publicar el evento {} (broker no disponible): {}",
                    evento, e.getMessage());
        }
    }
}
