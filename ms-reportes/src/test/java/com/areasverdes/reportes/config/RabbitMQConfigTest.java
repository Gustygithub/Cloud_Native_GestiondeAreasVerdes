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
