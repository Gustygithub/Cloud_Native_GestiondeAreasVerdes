package com.areasverdes.reportes.event;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.mensajeria.DlqProperties;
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
                        RabbitNames.CUADRILLA_PODA_QUEUE,
                        RabbitNames.AUDITORIA_REPORTES_QUEUE,
                        // Una DLQ por cola de trabajo (la de areas.reportes.queue la declara ms-areas).
                        RabbitNames.REPORTES_MANTENIMIENTO_DLQ,
                        RabbitNames.NOTIFICACIONES_COMPLETADO_DLQ,
                        RabbitNames.CUADRILLA_PODA_DLQ,
                        RabbitNames.AUDITORIA_REPORTES_DLQ);

        Queue reportes = context.getBean("reportesMantenimientoQueue", Queue.class);
        assertThat(reportes.isDurable()).isTrue();
        assertThat(reportes.getArguments()).containsEntry("x-dead-letter-exchange", RabbitNames.MANTENIMIENTO_DLX);

        // Todas las colas de trabajo hacen dead-letter al mismo DLX, cada una con la routing key de SU DLQ.
        for (String trabajo : List.of(RabbitNames.REPORTES_MANTENIMIENTO_QUEUE, RabbitNames.NOTIFICACIONES_COMPLETADO_QUEUE,
                RabbitNames.CUADRILLA_PODA_QUEUE, RabbitNames.AUDITORIA_REPORTES_QUEUE)) {
            Queue cola = context.getBeansOfType(Queue.class).values().stream()
                    .filter(q -> q.getName().equals(trabajo)).findFirst().orElseThrow();
            assertThat(cola.isDurable()).isTrue();
            assertThat(cola.getArguments())
                    .containsEntry("x-dead-letter-exchange", RabbitNames.MANTENIMIENTO_DLX)
                    .containsEntry("x-dead-letter-routing-key", trabajo + ".dlq");
        }

        // Las DLQ son durables y su único argumento es el tipo quorum (la retención sale de las políticas del broker).
        context.getBeansOfType(Queue.class).values().stream().filter(q -> q.getName().endsWith(".dlq"))
                .forEach(dlq -> {
                    assertThat(dlq.isDurable()).isTrue();
                    assertThat(dlq.getArguments()).containsOnlyKeys("x-queue-type");
                });

        // TODAS las colas (de trabajo y DLQ) son quorum: replicadas entre los nodos del clúster.
        assertThat(context.getBeansOfType(Queue.class).values())
                .allSatisfy(q -> assertThat(q.getArguments()).containsEntry("x-queue-type", "quorum"));

        // 3 de mantenimientos + 4 de las DLQ (una por cola) + 2 de Pub/Sub (cuadrilla y auditoría).
        assertThat(context.getBeansOfType(Binding.class)).hasSize(9);
        assertThat(context.getBeansOfType(Binding.class).values())
                .filteredOn(b -> b.getExchange().equals(RabbitNames.MANTENIMIENTO_DLX))
                .extracting(Binding::getDestination, Binding::getRoutingKey)
                .containsExactlyInAnyOrder(
                        org.assertj.core.api.Assertions.tuple(RabbitNames.REPORTES_MANTENIMIENTO_DLQ, RabbitNames.REPORTES_MANTENIMIENTO_DLQ),
                        org.assertj.core.api.Assertions.tuple(RabbitNames.NOTIFICACIONES_COMPLETADO_DLQ, RabbitNames.NOTIFICACIONES_COMPLETADO_DLQ),
                        org.assertj.core.api.Assertions.tuple(RabbitNames.CUADRILLA_PODA_DLQ, RabbitNames.CUADRILLA_PODA_DLQ),
                        org.assertj.core.api.Assertions.tuple(RabbitNames.AUDITORIA_REPORTES_DLQ, RabbitNames.AUDITORIA_REPORTES_DLQ));

        // 2 de mantenimientos + 2 de Pub/Sub.
        assertThat(registry.getListenerContainers()).hasSize(4);
        assertThat(registry.getListenerContainers()).noneMatch(c -> c.isRunning());
    }

    @Autowired
    private org.springframework.boot.autoconfigure.amqp.RabbitProperties rabbitProperties;

    @Test
    void elClienteSeConfiguraConLosDosNodosDelClusterParaReconectarSiUnoCae() {
        // Valor por defecto del application.yml (sin RABBITMQ_ADDRESSES / RABBITMQ_URL en el entorno de test).
        assertThat(rabbitProperties.determineAddresses()).isEqualTo("localhost:5672,localhost:5673");
    }

    @Test
    void lasDlqAdministradasEnElApplicationYmlSonUnaPorColaDeTrabajoYCoincidenConLasDeclaradas() {
        List<String> configuradas = context.getBean(DlqProperties.class).colas();

        assertThat(configuradas).containsExactlyInAnyOrder(
                RabbitNames.REPORTES_MANTENIMIENTO_DLQ, RabbitNames.NOTIFICACIONES_COMPLETADO_DLQ,
                RabbitNames.CUADRILLA_PODA_DLQ, RabbitNames.AUDITORIA_REPORTES_DLQ, RabbitNames.AREAS_REPORTES_DLQ);
        // Salvo la de ms-areas, toda DLQ configurada está declarada acá (y viceversa).
        List<String> declaradas = context.getBeansOfType(Queue.class).values().stream()
                .map(Queue::getName).filter(n -> n.endsWith(".dlq")).toList();
        assertThat(configuradas).containsAll(declaradas);
        assertThat(configuradas).filteredOn(n -> !declaradas.contains(n)).containsExactly(RabbitNames.AREAS_REPORTES_DLQ);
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
