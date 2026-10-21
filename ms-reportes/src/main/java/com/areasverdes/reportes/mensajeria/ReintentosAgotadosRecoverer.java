package com.areasverdes.reportes.mensajeria;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.core.NestedExceptionUtils;

import static com.areasverdes.reportes.config.RabbitNames.MANTENIMIENTO_DLQ;

/**
 * Qué hacer cuando se agotan los reintentos de un error recuperable: rechazar el mensaje sin
 * reencolar para que vaya a la DLQ.
 *
 * Por qué no sirve el recoverer por defecto de Spring Boot (RejectAndDontRequeueRecoverer): lanza una
 * ListenerExecutionFailedException que ENVUELVE a la AmqpRejectAndDontRequeueException. En acknowledge-mode
 * MANUAL el container solo hace basicNack cuando la excepción que le llega es, ella misma, una
 * AmqpRejectAndDontRequeueException con rejectManual=true; con la envuelta no hace nada y el mensaje queda
 * "unacked" para siempre. Esta clase lanza esa excepción directamente (y con AUTO funciona igual).
 */
public class ReintentosAgotadosRecoverer implements MessageRecoverer {

    private static final Logger log = LoggerFactory.getLogger(ReintentosAgotadosRecoverer.class);

    @Override
    public void recover(Message message, Throwable cause) {
        String cola = message.getMessageProperties().getConsumerQueue();
        long tag = message.getMessageProperties().getDeliveryTag();
        Throwable raiz = NestedExceptionUtils.getMostSpecificCause(cause);
        log.error("[DLQ] cola={} tag={} reintentos agotados ({}) → basicNack sin reencolar → DLQ {}",
                cola, tag, raiz.getMessage(), MANTENIMIENTO_DLQ);
        throw new AmqpRejectAndDontRequeueException("Reintentos agotados: " + raiz.getMessage(), true, cause);
    }
}
