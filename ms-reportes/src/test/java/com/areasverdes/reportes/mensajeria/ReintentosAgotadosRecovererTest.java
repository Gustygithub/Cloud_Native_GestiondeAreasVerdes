package com.areasverdes.reportes.mensajeria;

import org.apache.commons.logging.LogFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.listener.support.ContainerUtils;
import org.springframework.amqp.rabbit.retry.RejectAndDontRequeueRecoverer;
import org.springframework.amqp.rabbit.support.ListenerExecutionFailedException;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * El contrato que exige acknowledge-mode MANUAL: el container solo hace basicNack ante una
 * AmqpRejectAndDontRequeueException con rejectManual=true Y SIN envolver (ContainerUtils.isRejectManual).
 */
@ExtendWith(OutputCaptureExtension.class)
class ReintentosAgotadosRecovererTest {

    private static Message mensaje() {
        MessageProperties props = new MessageProperties();
        props.setConsumerQueue("reportes.mantenimiento.queue");
        props.setDeliveryTag(11L);
        return new Message("{}".getBytes(), props);
    }

    @Test
    void lanzaDirectamenteUnaAmqpRejectAndDontRequeueExceptionConRejectManual(CapturedOutput salida) {
        Throwable causa = new ListenerExecutionFailedException("falló", new IllegalStateException("BD caída"));

        Throwable lanzada = catchThrowable(() -> new ReintentosAgotadosRecoverer().recover(mensaje(), causa));

        assertThat(lanzada).isInstanceOf(AmqpRejectAndDontRequeueException.class);
        assertThat(((AmqpRejectAndDontRequeueException) lanzada).isRejectManual()).isTrue();
        assertThat(lanzada).hasMessageContaining("BD caída").hasCause(causa);
        // Lo que decide el container en MANUAL: hay que hacer nack, y sin reencolar.
        assertThat(ContainerUtils.isRejectManual(lanzada)).isTrue();
        assertThat(ContainerUtils.shouldRequeue(true, lanzada, LogFactory.getLog(getClass()))).isFalse();
        assertThat(salida.getOut()).contains("[DLQ] cola=reportes.mantenimiento.queue tag=11 reintentos agotados (BD caída)");
    }

    @Test
    void elRecovererPorDefectoDeSpringBootNoSirveEnManualPorqueEnvuelveLaExcepcion() {
        Throwable causa = new IllegalStateException("BD caída");

        Throwable lanzada = catchThrowable(() -> new RejectAndDontRequeueRecoverer().recover(mensaje(), causa));

        // Envuelta en ListenerExecutionFailedException y con rejectManual=false: en MANUAL el container
        // NO haría basicNack y el mensaje quedaría "unacked". Por eso existe ReintentosAgotadosRecoverer.
        assertThat(lanzada).isInstanceOf(ListenerExecutionFailedException.class);
        assertThat(ContainerUtils.isRejectManual(lanzada)).isFalse();
    }
}
