package com.areasverdes.reportes.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Publica en RabbitMQ los eventos de reportes solo cuando la transacción de ReporteService
 * CONFIRMÓ (mismo patrón que MantenimientoEventRelay en ms-areas): si hay rollback, no sale nada.
 */
@Component
public class ReporteEventRelay {

    private static final Logger log = LoggerFactory.getLogger(ReporteEventRelay.class);

    private final ReporteEventPublisher publisher;

    public ReporteEventRelay(ReporteEventPublisher publisher) {
        this.publisher = publisher;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void alConfirmarTransaccion(ReporteEvent evento) {
        try {
            publisher.publicar(evento);
        } catch (AmqpException e) {
            // La transacción ya confirmó: no se puede deshacer. Se registra para revisión manual.
            log.error("[PUB/SUB] No se pudo publicar el evento {} (broker no disponible): {}", evento, e.getMessage());
        }
    }
}
