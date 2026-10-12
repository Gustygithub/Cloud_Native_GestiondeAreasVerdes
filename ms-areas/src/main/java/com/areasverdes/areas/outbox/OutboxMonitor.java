package com.areasverdes.areas.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Alerta de eventos estancados en el outbox de ms-areas. Como MensajeriaMonitor, solo avisa
 * cuando el estado cambia: una vez al aparecer y una vez al recuperarse.
 */
@Component
public class OutboxMonitor {

    private static final Logger log = LoggerFactory.getLogger(OutboxMonitor.class);

    private final OutboxService outboxService;
    private final OutboxProperties props;
    private volatile boolean alertaActiva = false;

    public OutboxMonitor(OutboxService outboxService, OutboxProperties props) {
        this.outboxService = outboxService;
        this.props = props;
    }

    @Scheduled(fixedDelayString = "${outbox.monitor-intervalo-ms:30000}", initialDelay = 30_000)
    public void revisionProgramada() {
        if (props.programadoHabilitado()) {
            revisar();
        }
    }

    /** @return el mensaje de alerta si hay pendientes antiguos, o null. */
    public synchronized String revisar() {
        long antiguos;
        try {
            antiguos = outboxService.pendientesAntiguos();
        } catch (RuntimeException e) {
            log.warn("[OUTBOX] No se pudo revisar el outbox: {}", e.getMessage());
            return null;
        }
        String alerta = antiguos > 0 ? mensaje(antiguos) : null;
        if (alerta != null && !alertaActiva) {
            log.warn(alerta);
        } else if (alerta == null && alertaActiva) {
            log.info("[RECUPERADO] Outbox sin eventos pendientes antiguos");
        }
        alertaActiva = alerta != null;
        return alerta;
    }

    public static String mensaje(long pendientes) {
        return "[ALERTA] Outbox con " + pendientes + " eventos pendientes hace más de 1 minuto";
    }
}
