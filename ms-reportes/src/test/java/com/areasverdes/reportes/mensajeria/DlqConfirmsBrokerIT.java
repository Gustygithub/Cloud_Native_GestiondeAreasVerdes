package com.areasverdes.reportes.mensajeria;

import com.areasverdes.reportes.config.RabbitNames;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Con publisher-confirm-type=correlated, los canales del RabbitTemplate ya están en modo confirm.
 * Verifica contra un RabbitMQ REAL que el reproceso de la DLQ (basicPublish + waitForConfirmsOrDie
 * sobre ese canal) sigue funcionando. No corre con "mvn test"; no arranca listeners:
 *
 *   mvn test -Dtest=DlqConfirmsBrokerIT -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 *
 * El mensaje reprocesado va a reportes.mantenimiento.queue con la lista de reportes VACÍA: si un
 * ms-reportes lo consume, no cambia nada.
 */
@EnabledIfSystemProperty(named = "rabbit.it", matches = "true")
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:reportes_dlq_confirms_it;DB_CLOSE_DELAY=-1")
class DlqConfirmsBrokerIT {

    @MockBean private JwtDecoder jwtDecoder;

    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private AmqpAdmin amqpAdmin;
    @Autowired private DlqAdminService dlqAdminService;

    private long enDlq() {
        var info = amqpAdmin.getQueueInfo(RabbitNames.REPORTES_MANTENIMIENTO_DLQ);
        return info == null ? 0 : info.getMessageCount();
    }

    @Test
    void reprocesarFuncionaSobreUnCanalEnModoConfirm() throws Exception {
        amqpAdmin.purgeQueue(RabbitNames.REPORTES_MANTENIMIENTO_DLQ);
        Map<String, Object> xDeath = Map.of(
                "queue", RabbitNames.REPORTES_MANTENIMIENTO_QUEUE, "reason", "rejected", "count", 1L,
                "time", new Date(), "exchange", RabbitNames.MANTENIMIENTO_EXCHANGE,
                "routing-keys", List.of(RabbitNames.RK_MANTENIMIENTO_PROGRAMADO));
        var mensaje = MessageBuilder
                .withBody("{\"mantenimientoId\":0,\"areaVerdeId\":1,\"reporteIds\":[],\"estado\":\"PROGRAMADO\"}"
                        .getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setHeader("x-death", List.of(xDeath))
                .build();
        rabbitTemplate.send("", RabbitNames.REPORTES_MANTENIMIENTO_DLQ, mensaje); // directo a la DLQ
        for (int i = 0; i < 25 && enDlq() == 0; i++) Thread.sleep(200);
        assertThat(enDlq()).isEqualTo(1);

        List<MensajeDlq> listados = dlqAdminService.listar(10);
        System.out.println("[IT] x-death leído: " + listados.get(0).xDeath());

        ResultadoReproceso r = dlqAdminService.reprocesar(10);

        System.out.println("[IT] Reproceso sobre canal en modo confirm: " + r);
        assertThat(r.reprocesados()).isEqualTo(1);
        assertThat(enDlq()).isZero();
    }
}
