package com.areasverdes.reportes.event;

import com.areasverdes.reportes.config.RabbitNames;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Levanta el contexto completo SIN broker: los listeners existen pero no arrancan
 * (auto-startup=false en src/test/resources) y la topología está declarada.
 */
@SpringBootTest
class RabbitContextTest {

    @MockBean
    private RabbitTemplate rabbitTemplate;
    @MockBean
    private JwtDecoder jwtDecoder;

    @Autowired
    private ApplicationContext context;
    @Autowired
    private RabbitListenerEndpointRegistry registry;

    @Test
    void declaraLaTopologiaYRegistraLosDosListenersSinArrancarlos() {
        assertThat(context.getBeansOfType(Queue.class).values())
                .extracting(Queue::getName)
                .containsExactlyInAnyOrder(
                        RabbitNames.REPORTES_MANTENIMIENTO_QUEUE,
                        RabbitNames.NOTIFICACIONES_COMPLETADO_QUEUE,
                        RabbitNames.MANTENIMIENTO_DLQ);

        Queue reportes = context.getBean("reportesMantenimientoQueue", Queue.class);
        assertThat(reportes.isDurable()).isTrue();
        assertThat(reportes.getArguments()).containsEntry("x-dead-letter-exchange", RabbitNames.MANTENIMIENTO_DLX);

        assertThat(context.getBeansOfType(Binding.class)).hasSize(4); // 3 del exchange + 1 del DLX

        assertThat(registry.getListenerContainers()).hasSize(2);
        assertThat(registry.getListenerContainers()).noneMatch(c -> c.isRunning());
    }
}
