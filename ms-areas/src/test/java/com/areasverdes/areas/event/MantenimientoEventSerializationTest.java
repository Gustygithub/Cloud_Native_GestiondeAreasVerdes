package com.areasverdes.areas.event;

import com.areasverdes.areas.config.RabbitMQConfig;
import com.areasverdes.areas.entity.EstadoMantenimiento;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.support.converter.MessageConverter;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** El JSON que sale hacia RabbitMQ es el contrato que lee ms-reportes. */
class MantenimientoEventSerializationTest {

    @Test
    void serializaSoloLosCamposDelContratoComoJson() {
        MessageConverter converter = new RabbitMQConfig().jsonMessageConverter();
        MantenimientoEvent evento = MantenimientoEvent.de(5L, 1L, List.of(10L, 11L), EstadoMantenimiento.COMPLETADO);

        Message mensaje = converter.toMessage(evento, new MessageProperties());
        String json = new String(mensaje.getBody(), StandardCharsets.UTF_8);

        assertThat(mensaje.getMessageProperties().getContentType()).isEqualTo(MessageProperties.CONTENT_TYPE_JSON);
        assertThat(json)
                .contains("\"mantenimientoId\":5", "\"areaVerdeId\":1", "\"reporteIds\":[10,11]",
                        "\"estado\":\"COMPLETADO\"", "\"ocurridoEn\"")
                .doesNotContain("routingKey");
    }
}
