package com.areasverdes.areas.event;

import com.areasverdes.areas.config.RabbitNames;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.retry.RetryContext;
import org.springframework.retry.support.RetrySynchronizationManager;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Confirmaciones explícitas (acknowledge-mode MANUAL) del listener de trabajo. Cada mensaje
 * termina exactamente en una de estas decisiones, y todas quedan en el log:
 *
 *   [ACK]       procesado bien                          → basicAck
 *   [NACK]      error NO recuperable (datos inválidos)  → basicNack(requeue=false) → DLQ, sin reintentos
 *   [REINTENTO] error recuperable                       → la excepción sube al retry del container
 *   [DLQ]       reintentos agotados                     → lo decide ReintentosAgotadosRecoverer
 *
 * En MANUAL el container NO confirma nada por su cuenta: un listener que vuelva sin llamar a
 * confirmar() ni a rechazar() deja el mensaje "unacked" hasta que se cierre el canal.
 */
@Component
public class ConfirmacionManual {

    private static final Logger log = LoggerFactory.getLogger(ConfirmacionManual.class);

    private final int maxIntentos;

    public ConfirmacionManual(@Value("${spring.rabbitmq.listener.simple.retry.max-attempts:3}") int maxIntentos) {
        this.maxIntentos = maxIntentos;
    }

    /** Procesado con éxito: basicAck del mensaje (sin "multiple": solo este). */
    public void confirmar(Channel channel, long deliveryTag, String cola) throws IOException {
        channel.basicAck(deliveryTag, false);
        log.info("[ACK] cola={} tag={} procesado correctamente (intento {}/{})", cola, deliveryTag, intentoActual(), maxIntentos);
    }

    /**
     * Error que reintentar no arregla (routing key desconocida, área inexistente, evento incompleto...):
     * basicNack sin reencolar. El broker lo dead-letterea (DLX {@code areas.mantenimiento.dlx}) y se evita gastar los reintentos.
     * Después de rechazar, el listener debe VOLVER normalmente (no lanzar), o el mensaje se rechazaría dos veces.
     */
    public void rechazar(Channel channel, long deliveryTag, String cola, String motivo) throws IOException {
        channel.basicNack(deliveryTag, false, false);
        log.warn("[NACK] cola={} tag={} error no recuperable: {} → sin reencolar, va a la DLQ (DLX {})",
                cola, deliveryTag, motivo, RabbitNames.MANTENIMIENTO_DLX);
    }

    /**
     * Error recuperable (BD caída, timeout...): solo se registra. El listener vuelve a lanzar la
     * excepción para que la tome el retry del container (backoff) y, agotado, ReintentosAgotadosRecoverer.
     */
    public void registrarFalloRecuperable(String cola, long deliveryTag, RuntimeException error) {
        int intento = intentoActual();
        if (intento >= maxIntentos) {
            log.warn("[REINTENTO] cola={} tag={} intento {}/{} falló ({}): fue el último, sigue la DLQ",
                    cola, deliveryTag, intento, maxIntentos, error.getMessage());
        } else {
            log.warn("[REINTENTO] cola={} tag={} intento {}/{} falló ({}): se reintentará con backoff",
                    cola, deliveryTag, intento, maxIntentos, error.getMessage());
        }
    }

    /** Número de intento en curso (1 = primera entrega). Fuera del retry del container vale 1. */
    static int intentoActual() {
        RetryContext contexto = RetrySynchronizationManager.getContext();
        return contexto == null ? 1 : contexto.getRetryCount() + 1;
    }
}
