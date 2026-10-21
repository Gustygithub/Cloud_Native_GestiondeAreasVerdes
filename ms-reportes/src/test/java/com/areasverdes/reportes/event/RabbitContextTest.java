package com.areasverdes.reportes.event;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.mensajeria.ReintentosAgotadosRecoverer;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.listener.AbstractMessageListenerContainer;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.beans.DirectFieldAccessor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.util.List;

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
                        RabbitNames.MANTENIMIENTO_DLQ,
                        RabbitNames.CUADRILLA_PODA_QUEUE,
                        RabbitNames.AUDITORIA_REPORTES_QUEUE);

        Queue reportes = context.getBean("reportesMantenimientoQueue", Queue.class);
        assertThat(reportes.isDurable()).isTrue();
        assertThat(reportes.getArguments()).containsEntry("x-dead-letter-exchange", RabbitNames.MANTENIMIENTO_DLX);

        // Los suscriptores Pub/Sub reutilizan el mismo DLX que las colas de mantenimiento.
        for (String suscriptora : List.of(RabbitNames.CUADRILLA_PODA_QUEUE, RabbitNames.AUDITORIA_REPORTES_QUEUE)) {
            Queue cola = context.getBeansOfType(Queue.class).values().stream()
                    .filter(q -> q.getName().equals(suscriptora)).findFirst().orElseThrow();
            assertThat(cola.isDurable()).isTrue();
            assertThat(cola.getArguments())
                    .containsEntry("x-dead-letter-exchange", RabbitNames.MANTENIMIENTO_DLX)
                    .containsEntry("x-dead-letter-routing-key", RabbitNames.RK_DEAD_LETTER);
        }

        // 3 de mantenimientos + 1 del DLX + 2 de Pub/Sub (cuadrilla y auditoría).
        assertThat(context.getBeansOfType(Binding.class)).hasSize(6);

        // 2 de mantenimientos + 2 de Pub/Sub.
        assertThat(registry.getListenerContainers()).hasSize(4);
        assertThat(registry.getListenerContainers()).noneMatch(c -> c.isRunning());
    }

    @Test
    void losCuatroListenersDeTrabajoConfirmanEnModoManualConRetryYElRecovererPropio() {
        assertThat(registry.getListenerContainers())
                .allSatisfy(c -> {
                    AbstractMessageListenerContainer container = (AbstractMessageListenerContainer) c;
                    assertThat(container.getAcknowledgeMode()).isEqualTo(AcknowledgeMode.MANUAL);
                    // El retry de Boot (3 intentos) sigue activo en la factory manual.
                    assertThat(new DirectFieldAccessor(container).getPropertyValue("adviceChain")).isNotNull();
                });

        // La factory por defecto (la que usaría un listener RPC) sigue en AUTO.
        assertThat(context.getBean("rabbitListenerContainerFactory", SimpleRabbitListenerContainerFactory.class)
                .createListenerContainer().getAcknowledgeMode()).isEqualTo(AcknowledgeMode.AUTO);

        // Un único MessageRecoverer, el propio: Boot lo usa en el retry de ambas factories.
        assertThat(context.getBeansOfType(MessageRecoverer.class).values())
                .singleElement().isInstanceOf(ReintentosAgotadosRecoverer.class);
    }
}
