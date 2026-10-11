package com.areasverdes.reportes.event;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.outbox.OutboxService;
import org.springframework.stereotype.Component;

/**
 * Publica eventos de reportes en el topic exchange "reportes.events" a través del Transactional
 * Outbox: se guardan en la misma transacción que el cambio del reporte y OutboxRelay los envía
 * después del commit, marcándolos ENVIADO solo con el confirm del broker.
 */
@Component
public class ReporteEventPublisher {

    private final OutboxService outboxService;

    public ReporteEventPublisher(OutboxService outboxService) {
        this.outboxService = outboxService;
    }

    /** Debe llamarse dentro de una transacción (la del caso de uso). */
    public void publicar(ReporteEvent evento) {
        outboxService.registrar(RabbitNames.REPORTES_EVENTS_EXCHANGE, evento.routingKey(), evento,
                "reporte:" + evento.reporteId());
    }
}
