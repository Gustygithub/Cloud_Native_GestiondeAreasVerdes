package com.areasverdes.reportes.config;

import com.areasverdes.reportes.mensajeria.ReintentosAgotadosRecoverer;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.config.SimpleRabbitListenerContainerFactory;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.amqp.support.converter.DefaultJackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JavaTypeMapper;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.boot.autoconfigure.amqp.RabbitTemplateConfigurer;
import org.springframework.boot.autoconfigure.amqp.SimpleRabbitListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import com.areasverdes.reportes.outbox.CallbacksPublicacion;

import static com.areasverdes.reportes.config.RabbitNames.*;

/**
 * RabbitMQ en ms-reportes (consumidor). Declara la topología completa (es idempotente:
 * si ya existe en el broker con los mismos argumentos, no hace nada):
 *
 * Todas las colas (de trabajo y DLQ) son QUORUM: replicadas entre los nodos del clúster (README, "Clúster de 2 nodos").
 * Cambiar el tipo de una cola que ya existe da PRECONDITION_FAILED: hay que recrear el broker.
 *
 *   areas.mantenimiento.exchange (direct)
 *     ├─ mantenimiento.programado ─→ reportes.mantenimiento.queue
 *     ├─ mantenimiento.completado ─→ reportes.mantenimiento.queue
 *     └─ mantenimiento.completado ─→ notificaciones.completado.queue
 *
 *   Cada cola de trabajo tiene SU dead letter queue "<cola>.dlq": los mensajes rechazados salen por
 *   areas.mantenimiento.dlx (direct) con la routing key "<cola>.dlq" y llegan solo a la DLQ de su cola de origen.
 *   (Para las 4 colas de este servicio; areas.reportes.queue y su DLQ las declara ms-areas.)
 *
 * Publish/Subscribe de reportes (ms-reportes es productor y también suscriptor):
 *
 *   reportes.events (topic)
 *     ├─ reporte.creado.poda ─→ cuadrilla.poda.queue
 *     ├─ reporte.#           ─→ auditoria.reportes.queue
 *     ├─ reporte.creado.*    ─→ areas.reportes.queue   (la declara ms-areas)
 *     └─ reporte.resuelto.*  ─→ areas.reportes.queue   (segundo binding de la misma cola)
 *
 *   Sus colas también hacen dead-letter al mismo DLX, cada una a su DLQ (panel de Mensajería).
 */
@Configuration
public class RabbitMQConfig {

    /**
     * JSON con tipo INFERIDO: el productor manda en el header __TypeId__ su propia clase
     * (com.areasverdes.areas.event.MantenimientoEvent), que no existe acá. Con INFERRED se
     * ignora ese header y se deserializa al tipo del parámetro del @RabbitListener.
     */
    @Bean
    public MessageConverter jsonMessageConverter() {
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();
        DefaultJackson2JavaTypeMapper typeMapper = new DefaultJackson2JavaTypeMapper();
        typeMapper.setTypePrecedence(Jackson2JavaTypeMapper.TypePrecedence.INFERRED);
        typeMapper.setTrustedPackages("com.areasverdes.reportes.event");
        converter.setJavaTypeMapper(typeMapper);
        return converter;
    }

    @Bean
    public RabbitTemplate rabbitTemplate(RabbitTemplateConfigurer configurer,
                                         ConnectionFactory connectionFactory,
                                         MessageConverter jsonMessageConverter) {
        RabbitTemplate template = new RabbitTemplate();
        configurer.configure(template, connectionFactory);  // incluye spring.rabbitmq.template.reply-timeout
        template.setMessageConverter(jsonMessageConverter);
        // Ack del productor: loguea confirms (ack/nack) y returns (mensajes no enrutables, mandatory=true).
        template.setConfirmCallback(CallbacksPublicacion.confirm());
        template.setReturnsCallback(CallbacksPublicacion.returns());
        // Request/Reply: usar el correlationId que pone AreasRpcClient (un UUID por solicitud) en vez de
        // uno interno, para poder registrar el MISMO id en el cliente y en el servidor. No afecta a los
        // envíos sin respuesta (convertAndSend).
        template.setUserCorrelationId(true);
        return template;
    }

    /**
     * Factory por defecto (acknowledge-mode AUTO, el de spring.rabbitmq.listener.simple.*). Ningún
     * listener de trabajo de este servicio la usa (todos van con la manual), pero se mantiene como la
     * factory por defecto de Spring: cualquier @RabbitListener sin containerFactory (p. ej. uno RPC, cuya
     * respuesta se publica al volver el método) queda en AUTO. Parte de la config de Boot (prefetch,
     * retry) y fuerza el converter JSON.
     */
    @Bean
    public SimpleRabbitListenerContainerFactory rabbitListenerContainerFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer,
            ConnectionFactory connectionFactory,
            MessageConverter jsonMessageConverter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setMessageConverter(jsonMessageConverter);
        return factory;
    }

    /**
     * Factory de los listeners de trabajo: igual que la anterior (mismo prefetch y mismo retry de
     * spring.rabbitmq.listener.simple.retry.*) pero con acknowledge-mode MANUAL. Cada listener hace
     * basicAck al terminar bien y basicNack(requeue=false) ante un error no recuperable. Los errores
     * recuperables suben al retry y, agotados, a ReintentosAgotadosRecoverer.
     */
    @Bean(name = RabbitNames.MANUAL_ACK_CONTAINER_FACTORY)
    public SimpleRabbitListenerContainerFactory rabbitManualAckContainerFactory(
            SimpleRabbitListenerContainerFactoryConfigurer configurer,
            ConnectionFactory connectionFactory,
            MessageConverter jsonMessageConverter) {
        SimpleRabbitListenerContainerFactory factory = new SimpleRabbitListenerContainerFactory();
        configurer.configure(factory, connectionFactory);
        factory.setMessageConverter(jsonMessageConverter);
        factory.setAcknowledgeMode(AcknowledgeMode.MANUAL);
        return factory;
    }

    /**
     * Spring Boot lo toma solo (si hay un único MessageRecoverer) para el retry de los listeners. Reemplaza
     * al RejectAndDontRequeueRecoverer por defecto, que en MANUAL deja el mensaje sin ack.
     */
    @Bean
    public MessageRecoverer reintentosAgotadosRecoverer() {
        return new ReintentosAgotadosRecoverer();
    }

    // ---------- Exchange principal (mismo que declara ms-areas) ----------

    @Bean
    public DirectExchange mantenimientoExchange() {
        return ExchangeBuilder.directExchange(MANTENIMIENTO_EXCHANGE).durable(true).build();
    }

    // ---------- Dead letter ----------

    @Bean
    public DirectExchange mantenimientoDeadLetterExchange() {
        return ExchangeBuilder.directExchange(MANTENIMIENTO_DLX).durable(true).build();
    }

    // Una DLQ por cola de trabajo: "<cola>.dlq", enlazada al DLX con la routing key "<cola>.dlq".
    // Sin argumentos propios: la retención (TTL / max-length) la fijan las políticas de rabbitmq/definitions.json.

    @Bean
    public Queue reportesMantenimientoDlq() {
        return QueueBuilder.durable(REPORTES_MANTENIMIENTO_DLQ).quorum().build();
    }

    @Bean
    public Binding reportesMantenimientoDlqBinding() {
        return dlqBinding(reportesMantenimientoDlq());
    }

    @Bean
    public Queue notificacionesCompletadoDlq() {
        return QueueBuilder.durable(NOTIFICACIONES_COMPLETADO_DLQ).quorum().build();
    }

    @Bean
    public Binding notificacionesCompletadoDlqBinding() {
        return dlqBinding(notificacionesCompletadoDlq());
    }

    @Bean
    public Queue cuadrillaPodaDlq() {
        return QueueBuilder.durable(CUADRILLA_PODA_DLQ).quorum().build();
    }

    @Bean
    public Binding cuadrillaPodaDlqBinding() {
        return dlqBinding(cuadrillaPodaDlq());
    }

    @Bean
    public Queue auditoriaReportesDlq() {
        return QueueBuilder.durable(AUDITORIA_REPORTES_DLQ).quorum().build();
    }

    @Bean
    public Binding auditoriaReportesDlqBinding() {
        return dlqBinding(auditoriaReportesDlq());
    }

    /** La routing key del binding es el nombre de la propia DLQ: la cola de origen hace dead-letter con esa misma clave. */
    private Binding dlqBinding(Queue dlq) {
        return BindingBuilder.bind(dlq).to(mantenimientoDeadLetterExchange()).with(dlq.getName());
    }

    // ---------- Colas de consumidores (con dead letter hacia el DLX, cada una a SU DLQ) ----------

    @Bean
    public Queue reportesMantenimientoQueue() {
        return QueueBuilder.durable(REPORTES_MANTENIMIENTO_QUEUE).quorum()
                .deadLetterExchange(MANTENIMIENTO_DLX)
                .deadLetterRoutingKey(REPORTES_MANTENIMIENTO_DLQ)
                .build();
    }

    @Bean
    public Queue notificacionesCompletadoQueue() {
        return QueueBuilder.durable(NOTIFICACIONES_COMPLETADO_QUEUE).quorum()
                .deadLetterExchange(MANTENIMIENTO_DLX)
                .deadLetterRoutingKey(NOTIFICACIONES_COMPLETADO_DLQ)
                .build();
    }

    // ---------- Bindings de mantenimientos (3) ----------

    @Bean
    public Binding reportesProgramadoBinding() {
        return BindingBuilder.bind(reportesMantenimientoQueue())
                .to(mantenimientoExchange())
                .with(RK_MANTENIMIENTO_PROGRAMADO);
    }

    @Bean
    public Binding reportesCompletadoBinding() {
        return BindingBuilder.bind(reportesMantenimientoQueue())
                .to(mantenimientoExchange())
                .with(RK_MANTENIMIENTO_COMPLETADO);
    }

    @Bean
    public Binding notificacionesCompletadoBinding() {
        return BindingBuilder.bind(notificacionesCompletadoQueue())
                .to(mantenimientoExchange())
                .with(RK_MANTENIMIENTO_COMPLETADO);
    }

    // ---------- Publish/Subscribe de reportes (TOPIC exchange, productor) ----------

    @Bean
    public TopicExchange reportesEventsExchange() {
        return ExchangeBuilder.topicExchange(REPORTES_EVENTS_EXCHANGE).durable(true).build();
    }

    // ---------- Suscriptores propios de ms-reportes (cada uno con su DLQ, visibles en el panel de Mensajería) ----------

    @Bean
    public Queue cuadrillaPodaQueue() {
        return QueueBuilder.durable(CUADRILLA_PODA_QUEUE).quorum()
                .deadLetterExchange(MANTENIMIENTO_DLX)
                .deadLetterRoutingKey(CUADRILLA_PODA_DLQ)
                .build();
    }

    @Bean
    public Queue auditoriaReportesQueue() {
        return QueueBuilder.durable(AUDITORIA_REPORTES_QUEUE).quorum()
                .deadLetterExchange(MANTENIMIENTO_DLX)
                .deadLetterRoutingKey(AUDITORIA_REPORTES_DLQ)
                .build();
    }

    /** Solo reportes nuevos de PODA (coincidencia exacta de las 3 palabras). */
    @Bean
    public Binding cuadrillaPodaBinding() {
        return BindingBuilder.bind(cuadrillaPodaQueue()).to(reportesEventsExchange()).with(BK_CUADRILLA_PODA);
    }

    /** reporte.# → todo lo que empiece con "reporte." (creado y resuelto, cualquier categoría). */
    @Bean
    public Binding auditoriaReportesBinding() {
        return BindingBuilder.bind(auditoriaReportesQueue()).to(reportesEventsExchange()).with(BK_AUDITORIA);
    }
}
