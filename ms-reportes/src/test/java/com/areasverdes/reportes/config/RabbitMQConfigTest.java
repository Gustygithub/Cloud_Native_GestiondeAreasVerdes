package com.areasverdes.reportes.config;

import com.areasverdes.reportes.event.MantenimientoEvent;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConverter;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El mensaje de ms-areas llega con __TypeId__ = com.areasverdes.areas.event.MantenimientoEvent,
 * una clase que NO existe en ms-reportes. Con TypePrecedence.INFERRED debe deserializarse
 * igual al record local (el tipo del parámetro del listener).
 */
class RabbitMQConfigTest {

    private final RabbitMQConfig config = new RabbitMQConfig();

    @Test
    void cadaColaDeTrabajoHaceDeadLetterConLaRoutingKeyDeSuPropiaDlq() {
        assertThat(config.reportesMantenimientoQueue().getArguments())
                .containsEntry("x-dead-letter-exchange", "areas.mantenimiento.dlx")
                .containsEntry("x-dead-letter-routing-key", "reportes.mantenimiento.queue.dlq");
        assertThat(config.notificacionesCompletadoQueue().getArguments())
                .containsEntry("x-dead-letter-routing-key", "notificaciones.completado.queue.dlq");
        assertThat(config.cuadrillaPodaQueue().getArguments())
                .containsEntry("x-dead-letter-routing-key", "cuadrilla.poda.queue.dlq");
        assertThat(config.auditoriaReportesQueue().getArguments())
                .containsEntry("x-dead-letter-routing-key", "auditoria.reportes.queue.dlq");
    }

    @Test
    void cadaDlqSeEnlazaAlDlxConSuPropioNombreComoRoutingKey() {
        assertThat(config.reportesMantenimientoDlqBinding())
                .satisfies(b -> {
                    assertThat(b.getExchange()).isEqualTo("areas.mantenimiento.dlx");
                    assertThat(b.getDestination()).isEqualTo("reportes.mantenimiento.queue.dlq");
                    assertThat(b.getRoutingKey()).isEqualTo("reportes.mantenimiento.queue.dlq");
                });
        assertThat(config.notificacionesCompletadoDlqBinding().getRoutingKey()).isEqualTo("notificaciones.completado.queue.dlq");
        assertThat(config.cuadrillaPodaDlqBinding().getRoutingKey()).isEqualTo("cuadrilla.poda.queue.dlq");
        assertThat(config.auditoriaReportesDlqBinding().getRoutingKey()).isEqualTo("auditoria.reportes.queue.dlq");
    }

    @Test
    void elNombreDeLaDlqSeDerivaDeLaColaConElSufijoDlq() {
        assertThat(RabbitNames.dlqDe("reportes.mantenimiento.queue")).isEqualTo(RabbitNames.REPORTES_MANTENIMIENTO_DLQ);
        assertThat(RabbitNames.AREAS_REPORTES_DLQ).isEqualTo("areas.reportes.queue.dlq");
    }

    @Test
    void laFactoryManualUsaAcknowledgeModeManualYLaPorDefectoAuto() {
        var configurer = new org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer(
                new org.springframework.boot.autoconfigure.amqp.RabbitProperties());
        var conexion = org.mockito.Mockito.mock(org.springframework.amqp.rabbit.connection.ConnectionFactory.class);
        MessageConverter converter = config.jsonMessageConverter();

        assertThat(config.rabbitManualAckContainerFactory(configurer, conexion, converter)
                .createListenerContainer().getAcknowledgeMode())
                .isEqualTo(org.springframework.amqp.core.AcknowledgeMode.MANUAL);
        assertThat(config.rabbitListenerContainerFactory(configurer, conexion, converter)
                .createListenerContainer().getAcknowledgeMode())
                .isEqualTo(org.springframework.amqp.core.AcknowledgeMode.AUTO);
    }

    @Test
    void deserializaElEventoDeMsAreasAlRecordLocalIgnorandoSuTypeId() {
        MessageConverter converter = new RabbitMQConfig().jsonMessageConverter();

        String json = """
                {"mantenimientoId":7,"areaVerdeId":1,"reporteIds":[10,11],
                 "estado":"COMPLETADO","ocurridoEn":"2026-09-23T12:00:00Z"}
                """;
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setHeader("__TypeId__", "com.areasverdes.areas.event.MantenimientoEvent");
        props.setInferredArgumentType(MantenimientoEvent.class);

        Object resultado = converter.fromMessage(new Message(json.getBytes(StandardCharsets.UTF_8), props));

        assertThat(resultado).isInstanceOf(MantenimientoEvent.class);
        MantenimientoEvent evento = (MantenimientoEvent) resultado;
        assertThat(evento.mantenimientoId()).isEqualTo(7L);
        assertThat(evento.reporteIds()).containsExactly(10L, 11L);
        assertThat(evento.estado()).isEqualTo("COMPLETADO");
        assertThat(evento.ocurridoEn()).isNotNull();
    }
}
