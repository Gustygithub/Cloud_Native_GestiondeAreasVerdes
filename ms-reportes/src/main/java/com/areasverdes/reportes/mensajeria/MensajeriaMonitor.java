package com.areasverdes.reportes.mensajeria;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.areasverdes.reportes.outbox.OutboxService;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Revisa periódicamente las colas de trabajo y sus DLQ (una por cola) y registra alertas en el log.
 *
 * Solo avisa cuando el estado CAMBIA: una alerta nueva se registra una vez (WARN) y, cuando
 * desaparece, se registra la recuperación (INFO). Mientras la condición persiste no se repite.
 * Si el broker no responde, se registra como alerta y la aplicación sigue funcionando.
 */
@Component
public class MensajeriaMonitor {

    private static final Logger log = LoggerFactory.getLogger(MensajeriaMonitor.class);

    private static final String CLAVE_BROKER = "broker";
    private static final String CLAVE_OUTBOX = "outbox";

    private final AmqpAdmin amqpAdmin;
    private final MensajeriaMonitorProperties props;
    /** Las DLQ que se vigilan (mensajeria.dlq.colas): una por cola de trabajo. */
    private final DlqProperties dlqProps;
    /** Compartido con DlqAdminService: las DLQ no se cuentan mientras una inspección/reproceso las tiene tomadas. */
    private final DlqLock dlqLock;
    /** Outbox de ms-reportes (el de ms-areas lo vigila su propio OutboxMonitor). */
    private final OutboxService outboxService;

    /** Alertas activas: clave estable (p. ej. "dlq", "acumulacion:<cola>") → alerta. */
    private final Map<String, Alerta> activas = new LinkedHashMap<>();
    private EstadoMensajeria ultimoEstado = new EstadoMensajeria(null, false, List.of(), List.of());

    public MensajeriaMonitor(AmqpAdmin amqpAdmin, MensajeriaMonitorProperties props, DlqProperties dlqProps,
                             DlqLock dlqLock, OutboxService outboxService) {
        this.amqpAdmin = amqpAdmin;
        this.props = props;
        this.dlqProps = dlqProps;
        this.dlqLock = dlqLock;
        this.outboxService = outboxService;
    }

    /** Solo corre si la programación está habilitada (ver SchedulingConfig). */
    @Scheduled(fixedDelayString = "${mensajeria.monitor.intervalo-ms:30000}",
               initialDelayString = "${mensajeria.monitor.intervalo-ms:30000}")
    public void revisionProgramada() {
        revisar();
    }

    /** Revisa las colas ahora, registra los cambios de estado y devuelve la foto actual. */
    public synchronized EstadoMensajeria revisar() {
        Map<String, Alerta> detectadas = new LinkedHashMap<>();
        List<EstadoCola> colas = new ArrayList<>();
        boolean brokerDisponible = true;

        try {
            for (String cola : props.colasTrabajo()) {
                EstadoCola estado = consultar(cola, "trabajo");
                colas.add(estado);
                if (estado.mensajes() > props.umbralAcumulacion()) {
                    detectadas.put("acumulacion:" + cola, new Alerta(
                            "[ALERTA] Acumulación en " + cola + " (" + estado.mensajes() + " mensajes, umbral " + props.umbralAcumulacion() + ")",
                            "[RECUPERADO] " + cola + " volvió bajo el umbral de acumulación"));
                }
                if (estado.consumidores() < props.minConsumidores()) {
                    detectadas.put("sin-consumidores:" + cola, new Alerta(
                            "[ALERTA] " + cola + " sin consumidores",
                            "[RECUPERADO] " + cola + " tiene consumidores nuevamente"));
                }
            }
            // Una DLQ por cola de trabajo: cada una tiene su propia alerta (clave "dlq:<nombre>").
            List<EstadoCola> estadosDlq = dlqLock.conLock(() -> dlqProps.colas().stream()
                    .map(nombre -> consultar(nombre, "dlq")).toList());
            for (EstadoCola dlq : estadosDlq) {
                colas.add(dlq);
                if (dlq.mensajes() > props.umbralDlq()) {
                    detectadas.put("dlq:" + dlq.nombre(), new Alerta(
                            "[ALERTA] DLQ " + dlq.nombre() + " con " + dlq.mensajes() + " mensajes sin procesar",
                            "[RECUPERADO] DLQ " + dlq.nombre() + " sin mensajes pendientes"));
                }
            }
        } catch (RuntimeException e) {
            // Sin broker no se pueden evaluar las colas: se conservan las alertas conocidas y se suma la de conexión.
            brokerDisponible = false;
            colas.clear();
            detectadas.putAll(activas);
            detectadas.remove(CLAVE_BROKER);
            detectadas.put(CLAVE_BROKER, new Alerta(
                    "[ALERTA] No se puede conectar con RabbitMQ: " + e.getMessage(),
                    "[RECUPERADO] Conexión con RabbitMQ restablecida"));
        }

        // El outbox es una tabla local: se revisa aunque el broker esté caído (justo ahí se acumula).
        detectadas.remove(CLAVE_OUTBOX);
        try {
            long antiguos = outboxService.pendientesAntiguos();
            if (antiguos > 0) {
                detectadas.put(CLAVE_OUTBOX, new Alerta(
                        "[ALERTA] Outbox con " + antiguos + " eventos pendientes hace más de 1 minuto",
                        "[RECUPERADO] Outbox sin eventos pendientes antiguos"));
            }
        } catch (RuntimeException e) {
            log.warn("[OUTBOX] No se pudo revisar el outbox: {}", e.getMessage());
        }

        registrarCambios(detectadas);
        ultimoEstado = new EstadoMensajeria(Instant.now(), brokerDisponible, List.copyOf(colas),
                activas.values().stream().map(Alerta::mensaje).toList());
        return ultimoEstado;
    }

    /** Última foto calculada (sin consultar al broker). */
    public synchronized EstadoMensajeria ultimoEstado() {
        return ultimoEstado;
    }

    private EstadoCola consultar(String cola, String tipo) {
        QueueInformation info = amqpAdmin.getQueueInfo(cola);
        if (info == null) {
            return new EstadoCola(cola, tipo, 0, 0, false);
        }
        return new EstadoCola(cola, tipo, info.getMessageCount(), info.getConsumerCount(), true);
    }

    private void registrarCambios(Map<String, Alerta> detectadas) {
        for (Map.Entry<String, Alerta> entrada : detectadas.entrySet()) {
            if (!activas.containsKey(entrada.getKey())) {
                log.warn(entrada.getValue().mensaje());
            }
        }
        for (Map.Entry<String, Alerta> entrada : activas.entrySet()) {
            if (!detectadas.containsKey(entrada.getKey())) {
                log.info(entrada.getValue().recuperacion());
            }
        }
        // Se reemplaza el contenido para que el texto refleje los valores actuales (p. ej. N de la DLQ).
        activas.clear();
        activas.putAll(detectadas);
    }

    private record Alerta(String mensaje, String recuperacion) {
    }
}
