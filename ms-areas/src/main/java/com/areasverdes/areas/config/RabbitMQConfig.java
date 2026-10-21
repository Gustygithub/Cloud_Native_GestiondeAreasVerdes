package com.areasverdes.areas.config;

import com.areasverdes.areas.event.ReintentosAgotadosRecoverer;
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
import com.areasverdes.areas.outbox.CallbacksPublicacion;

/**
 * RabbitMQ en ms-areas. Los mensajes viajan como JSON para no compartir clases Java.
 *
 * Todas las colas son QUORUM (replicadas entre los nodos del clúster, ver README "Clúster de 2 nodos").
 * Cambiar el tipo de una cola que ya existe da PRECONDITION_FAILED: hay que recrear el broker.
 *
 * - Productor de mantenimientos: solo declara su exchange; no conoce qué colas lo escuchan.
 * - Suscriptor de reportes (Pub/Sub): declara SU cola "areas.reportes.queue" enlazada con
 *   "reporte.creado.*" y "reporte.resuelto.*" al topic exchange de ms-reportes. Exchange y DLX se declaran también acá
 *   (idempotente) para que la cola funcione aunque ms-areas arranque primero.
 */
@Configuration
public class RabbitMQConfig {

    /**
     * JSON con tipo INFERIDO: ms-reportes manda en __TypeId__ su propia clase
     * (com.areasverdes.reportes.event.ReporteEvent), que acá no existe. Con INFERRED se
     * deserializa al tipo del parámetro del @RabbitListener.
     */
    @Bean
    public MessageConverter jsonMessageConverter() {
        Jackson2JsonMessageConverter converter = new Jackson2JsonMessageConverter();
        DefaultJackson2JavaTypeMapper typeMapper = new DefaultJackson2JavaTypeMapper();
        typeMapper.setTypePrecedence(Jackson2JavaTypeMapper.TypePrecedence.INFERRED);
        typeMapper.setTrustedPackages("com.areasverdes.areas.event");
        converter.setJavaTypeMapper(typeMapper);
        return converter;
    }

    /** Parte de la config de Boot (spring.rabbitmq.*) y fuerza el converter JSON. */
    @Bean
    public RabbitTemplate rabbitTemplate(RabbitTemplateConfigurer configurer,
                                         ConnectionFactory connectionFactory,
                                         MessageConverter jsonMessageConverter) {
        RabbitTemplate template = new RabbitTemplate();
        configurer.configure(template, connectionFactory);
        template.setMessageConverter(jsonMessageConverter);
        // Ack del productor: loguea confirms (ack/nack) y returns (mensajes no enrutables, mandatory=true).
        template.setConfirmCallback(CallbacksPublicacion.confirm());
        template.setReturnsCallback(CallbacksPublicacion.returns());
        return template;
    }

    /**
     * Factory por defecto (acknowledge-mode AUTO, el de spring.rabbitmq.listener.simple.*): la usa el
     * servidor RPC (ConsultaAreaRpcServer), cuya respuesta se publica al volver el método.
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
     * Factory del listener de trabajo: igual que la anterior (mismo prefetch y mismo retry de
     * spring.rabbitmq.listener.simple.retry.*) pero con acknowledge-mode MANUAL. El listener hace basicAck al
     * terminar bien y basicNack(requeue=false) ante un error no recuperable. Los errores recuperables suben al
     * retry y, agotados, a ReintentosAgotadosRecoverer.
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

    @Bean
    public DirectExchange mantenimientoExchange() {
        return ExchangeBuilder.directExchange(RabbitNames.MANTENIMIENTO_EXCHANGE).durable(true).build();
    }

    // ---------- Suscriptor Pub/Sub de reportes ----------

    @Bean
    public TopicExchange reportesEventsExchange() {
        return ExchangeBuilder.topicExchange(RabbitNames.REPORTES_EVENTS_EXCHANGE).durable(true).build();
    }

    /** Mismo DLX (direct, durable) que declara ms-reportes; declararlo de nuevo no cambia nada. */
    @Bean
    public DirectExchange mantenimientoDeadLetterExchange() {
        return ExchangeBuilder.directExchange(RabbitNames.MANTENIMIENTO_DLX).durable(true).build();
    }

    /** Dead letter hacia SU propia DLQ (areas.reportes.queue.dlq): la routing key es el nombre de esa DLQ. */
    @Bean
    public Queue areasReportesQueue() {
        return QueueBuilder.durable(RabbitNames.AREAS_REPORTES_QUEUE).quorum()
                .deadLetterExchange(RabbitNames.MANTENIMIENTO_DLX)
                .deadLetterRoutingKey(RabbitNames.AREAS_REPORTES_DLQ)
                .build();
    }

    /**
     * La DLQ de la cola la declara su dueño (ms-areas), no ms-reportes: así un mensaje rechazado nunca se
     * pierde por no haber arrancado el otro servicio (un dead-letter sin binding se descarta en silencio).
     * Sin argumentos propios; la retención la fija una política de rabbitmq/definitions.json.
     */
    @Bean
    public Queue areasReportesDlq() {
        return QueueBuilder.durable(RabbitNames.AREAS_REPORTES_DLQ).quorum().build();
    }

    @Bean
    public Binding areasReportesDlqBinding() {
        return BindingBuilder.bind(areasReportesDlq())
                .to(mantenimientoDeadLetterExchange())
                .with(RabbitNames.AREAS_REPORTES_DLQ);
    }

    // ---------- Servidor RPC (Request/Reply) ----------

    @Bean
    public DirectExchange areasRpcExchange() {
        return ExchangeBuilder.directExchange(RabbitNames.AREAS_RPC_EXCHANGE).durable(true).build();
    }

    /**
     * Durable, quorum y SIN dead-letter: una consulta que falla se responde con existe=false / motivo.
     * Quorum es compatible con el RPC: soporta el {@code expiration} por mensaje (una consulta sin respuesta
     * vence igual) y el direct reply-to del cliente no depende del tipo de cola.
     */
    @Bean
    public Queue areasConsultaQueue() {
        return QueueBuilder.durable(RabbitNames.AREAS_CONSULTA_QUEUE).quorum().build();
    }

    @Bean
    public Binding areasConsultaBinding() {
        return BindingBuilder.bind(areasConsultaQueue()).to(areasRpcExchange()).with(RabbitNames.RK_AREA_CONSULTAR);
    }

    /** Dos bindings a la MISMA cola: agregar un binding no cambia los argumentos de la cola. */
    @Bean
    public Binding areasReportesCreadosBinding() {
        return BindingBuilder.bind(areasReportesQueue()).to(reportesEventsExchange()).with(RabbitNames.BK_AREAS_REPORTES_CREADOS);
    }

    @Bean
    public Binding areasReportesResueltosBinding() {
        return BindingBuilder.bind(areasReportesQueue()).to(reportesEventsExchange()).with(RabbitNames.BK_AREAS_REPORTES_RESUELTOS);
    }
}
