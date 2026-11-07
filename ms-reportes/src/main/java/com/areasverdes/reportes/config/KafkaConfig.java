package com.areasverdes.reportes.config;

import com.areasverdes.reportes.messaging.kafka.KafkaTopics;
import com.areasverdes.reportes.messaging.kafka.ReporteKafkaEvent;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import jakarta.validation.ValidationException;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.support.JacksonUtils;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.kafka.support.serializer.JsonSerializer;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.util.backoff.FixedBackOff;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Configuración de Kafka de ms-reportes (complementa a RabbitMQConfig, no la reemplaza).
 *
 * - Productor: StringSerializer para la key (areaVerdeId) y JsonSerializer sin headers de tipo
 *   para el value (spring.json.add.type.headers=false en application.yml); byte[] se publica tal
 *   cual, para que el DLT reciba los bytes originales de un mensaje que no se pudo deserializar.
 * - Consumidor: ErrorHandlingDeserializer + JsonDeserializer con tipo por defecto local (yml).
 * - Errores: DefaultErrorHandler con ExponentialBackOff (1 s, x2, 3 reintentos) y luego
 *   DeadLetterPublishingRecoverer → &lt;tópico&gt;.DLT en la MISMA partición. Las excepciones de
 *   validación/deserialización/conversión no se reintentan: van directo al DLT.
 * - Tópicos: NewTopic con particiones/retención del contrato y réplicas por propiedad
 *   (app.kafka.topicos.replicas / min-isr; en tests 1). Con app.kafka.habilitado=false no se
 *   declaran tópicos ni se crean listeners (los productores omiten el envío).
 */
@Configuration
public class KafkaConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    /** ObjectMapper de Kafka: JavaTimeModule, Instant como ISO-8601 y tolerante a campos desconocidos. */
    static ObjectMapper kafkaObjectMapper() {
        ObjectMapper mapper = JacksonUtils.enhancedObjectMapper();
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        return mapper;
    }

    @Bean
    public ProducerFactory<String, Object> kafkaProducerFactory(KafkaProperties kafkaProperties) {
        Map<String, Object> props = kafkaProperties.buildProducerProperties(null);
        Map<Class<?>, Serializer<?>> delegados = new LinkedHashMap<>();
        delegados.put(byte[].class, new ByteArraySerializer());
        delegados.put(Object.class, new JsonSerializer<>(kafkaObjectMapper()));
        // assignable=true: cualquier tipo que no sea byte[] se serializa como JSON.
        return new DefaultKafkaProducerFactory<>(props, new StringSerializer(),
                new DelegatingByTypeSerializer(delegados, true));
    }

    /** Template tipado para el productor de reportes.eventos. */
    @Bean
    @SuppressWarnings({"unchecked", "rawtypes"})
    public KafkaTemplate<String, ReporteKafkaEvent> reporteKafkaTemplate(ProducerFactory<String, Object> kafkaProducerFactory) {
        return new KafkaTemplate<>((ProducerFactory) kafkaProducerFactory);
    }

    /** Template genérico (objetos o byte[]) que usa el DeadLetterPublishingRecoverer. */
    @Bean
    public KafkaTemplate<String, Object> dltKafkaTemplate(ProducerFactory<String, Object> kafkaProducerFactory) {
        return new KafkaTemplate<>(kafkaProducerFactory);
    }

    /**
     * Manejador de errores de los listeners (lo toma el kafkaListenerContainerFactory de Spring Boot).
     * Tras agotar reintentos, publica en &lt;tópico&gt;.DLT conservando la partición original.
     */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, Object> dltKafkaTemplate,
                                                 @Value("${app.kafka.reintentos.intervalo-inicial-ms:1000}") long intervaloInicial,
                                                 @Value("${app.kafka.reintentos.multiplicador:2.0}") double multiplicador,
                                                 @Value("${app.kafka.reintentos.maximo:3}") int maxReintentos) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(dltKafkaTemplate,
                (registro, ex) -> new TopicPartition(registro.topic() + KafkaTopics.SUFIJO_DLT, registro.partition()));

        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(maxReintentos);
        backOff.setInitialInterval(intervaloInicial);
        backOff.setMultiplier(multiplicador);

        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        // Un payload inválido o ilegible no se arregla reintentando: directo al DLT.
        handler.addNotRetryableExceptions(
                ValidationException.class,               // incluye ConstraintViolationException
                DeserializationException.class,
                org.springframework.kafka.support.converter.ConversionException.class,
                org.springframework.messaging.converter.MessageConversionException.class,
                IllegalArgumentException.class);
        handler.setRetryListeners((registro, ex, intento) ->
                log.warn("[Kafka] Falló el intento {} de {}-{}@{}: {}", intento, registro.topic(), registro.partition(),
                        registro.offset(), ex.getMessage()));
        return handler;
    }

    /**
     * Fábrica de listeners para los DLT: lee key y value como String (un mensaje muerto puede no ser
     * JSON válido) y, si el log fallara, no reintenta ni vuelve a publicar en otro DLT.
     */
    @Bean
    @SuppressWarnings({"unchecked", "rawtypes"})
    public ConcurrentKafkaListenerContainerFactory<Object, Object> kafkaDltListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer, KafkaProperties kafkaProperties) {
        Map<String, Object> props = kafkaProperties.buildConsumerProperties(null);
        props.remove(ErrorHandlingDeserializer.VALUE_DESERIALIZER_CLASS);
        ConcurrentKafkaListenerContainerFactory<Object, Object> factory = new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(factory, (ConsumerFactory) new DefaultKafkaConsumerFactory<String, String>(
                props, new StringDeserializer(), new StringDeserializer()));
        factory.setConcurrency(1);
        factory.setCommonErrorHandler(new DefaultErrorHandler(new FixedBackOff(0L, 0L)));
        return factory;
    }

    /** Declaración de tópicos del contrato. Solo si Kafka está habilitado. */
    @Configuration
    @ConditionalOnProperty(prefix = "app.kafka", name = "habilitado", havingValue = "true", matchIfMissing = true)
    static class TopicosConfig {

        private final int replicas;
        private final String minIsr;

        TopicosConfig(@Value("${app.kafka.topicos.replicas:3}") int replicas,
                      @Value("${app.kafka.topicos.min-isr:2}") int minIsr) {
            this.replicas = replicas;
            this.minIsr = String.valueOf(minIsr);
        }

        @Bean
        public NewTopic topicoReportesEventos() {
            return TopicBuilder.name(KafkaTopics.REPORTES_EVENTOS)
                    .partitions(KafkaTopics.PARTICIONES_REPORTES)
                    .replicas(replicas)
                    .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                    .config(TopicConfig.RETENTION_MS_CONFIG, KafkaTopics.RETENCION_REPORTES_MS)
                    .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, minIsr)
                    .build();
        }

        @Bean
        public NewTopic topicoMantenimientosEventos() {
            return TopicBuilder.name(KafkaTopics.MANTENIMIENTOS_EVENTOS)
                    .partitions(KafkaTopics.PARTICIONES_MANTENIMIENTOS)
                    .replicas(replicas)
                    .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                    .config(TopicConfig.RETENTION_MS_CONFIG, KafkaTopics.RETENCION_MANTENIMIENTOS_MS)
                    .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, minIsr)
                    .build();
        }

        @Bean
        public NewTopic topicoReportesEventosDlt() {
            return dlt(KafkaTopics.REPORTES_EVENTOS_DLT, KafkaTopics.PARTICIONES_REPORTES);
        }

        @Bean
        public NewTopic topicoMantenimientosEventosDlt() {
            return dlt(KafkaTopics.MANTENIMIENTOS_EVENTOS_DLT, KafkaTopics.PARTICIONES_MANTENIMIENTOS);
        }

        /** Mismas particiones que el origen: el recoverer publica en la misma partición. */
        private NewTopic dlt(String nombre, int particiones) {
            return TopicBuilder.name(nombre)
                    .partitions(particiones)
                    .replicas(replicas)
                    .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                    .config(TopicConfig.RETENTION_MS_CONFIG, KafkaTopics.RETENCION_DLT_MS)
                    .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, minIsr)
                    .build();
        }
    }
}
