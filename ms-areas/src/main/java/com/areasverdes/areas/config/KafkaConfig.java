package com.areasverdes.areas.config;

import com.areasverdes.areas.messaging.kafka.KafkaTopics;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.validation.ValidationException;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.TopicConfig;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.kafka.DefaultKafkaProducerFactoryCustomizer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.converter.ConversionException;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.kafka.support.serializer.JsonSerializer;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.messaging.converter.MessageConversionException;
import org.springframework.util.backoff.FixedBackOff;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Configuración de Kafka de ms-areas (contrato compartido). Los clientes (bootstrap, acks,
 * idempotencia, isolation.level, etc.) se definen en application.yml bajo spring.kafka; aquí van:
 * <ul>
 *   <li>Tópicos (NewTopic) con particiones del contrato y réplicas por propiedad
 *       (app.kafka.topicos.replicas / min-isr; en tests 1).</li>
 *   <li>Serializador JSON con fechas ISO-8601 (Instant) y LocalDate "yyyy-MM-dd".</li>
 *   <li>DefaultErrorHandler: ExponentialBackOff 1 s ×2, máx. 3 reintentos y luego
 *       DeadLetterPublishingRecoverer al tópico "&lt;origen&gt;.DLT" en la MISMA partición.</li>
 *   <li>Factory propia para el listener del DLT (valor como texto, sin recuperación).</li>
 * </ul>
 * Kafka complementa a RabbitMQ: nada de esto toca RabbitMQConfig ni el outbox.
 */
@Configuration
public class KafkaConfig implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    private static final String RETENCION_7_DIAS = "604800000";
    private static final String RETENCION_14_DIAS = "1209600000";
    private static final String RETENCION_30_DIAS = "2592000000";

    /**
     * Factory del productor del recoverer DLT. No se expone como bean de tipo ProducerFactory (eso
     * desactivaría el ProducerFactory/KafkaTemplate autoconfigurados de Spring Boot), así que se
     * cierra en {@link #destroy()}: flush ordenado de los envíos al DLT en vuelo al apagar.
     */
    private volatile DefaultKafkaProducerFactory<String, Object> factoryDlt;

    // ---------------------------------------------------------------- tópicos

    /**
     * Declara todos los tópicos del contrato: el primer servicio que arranca los crea y los demás
     * encuentran la misma definición (KafkaAdmin no modifica tópicos existentes).
     */
    @Bean
    @ConditionalOnProperty(name = "app.kafka.habilitado", havingValue = "true", matchIfMissing = true)
    public KafkaAdmin.NewTopics topicosAreasVerdes(@Value("${app.kafka.topicos.replicas:3}") int replicas,
                                                   @Value("${app.kafka.topicos.min-isr:2}") int minIsr) {
        String isr = String.valueOf(minIsr);
        return new KafkaAdmin.NewTopics(
                TopicBuilder.name(KafkaTopics.REPORTES_EVENTOS)
                        .partitions(KafkaTopics.PARTICIONES_REPORTES).replicas(replicas)
                        .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                        .config(TopicConfig.RETENTION_MS_CONFIG, RETENCION_7_DIAS)
                        .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, isr)
                        .build(),
                TopicBuilder.name(KafkaTopics.MANTENIMIENTOS_EVENTOS)
                        .partitions(KafkaTopics.PARTICIONES_MANTENIMIENTOS).replicas(replicas)
                        .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                        .config(TopicConfig.RETENTION_MS_CONFIG, RETENCION_30_DIAS)
                        .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, isr)
                        .build(),
                TopicBuilder.name(KafkaTopics.METRICAS_AREA)
                        .partitions(KafkaTopics.PARTICIONES_METRICAS).replicas(replicas)
                        .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_COMPACT)
                        .config(TopicConfig.MIN_CLEANABLE_DIRTY_RATIO_CONFIG, "0.1")
                        .config(TopicConfig.SEGMENT_MS_CONFIG, "3600000")
                        .config(TopicConfig.DELETE_RETENTION_MS_CONFIG, "86400000")
                        .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, isr)
                        .build(),
                // DLT con las mismas particiones que el origen: el recoverer conserva la partición.
                TopicBuilder.name(KafkaTopics.REPORTES_EVENTOS_DLT)
                        .partitions(KafkaTopics.PARTICIONES_REPORTES).replicas(replicas)
                        .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                        .config(TopicConfig.RETENTION_MS_CONFIG, RETENCION_14_DIAS)
                        .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, isr)
                        .build(),
                TopicBuilder.name(KafkaTopics.MANTENIMIENTOS_EVENTOS_DLT)
                        .partitions(KafkaTopics.PARTICIONES_MANTENIMIENTOS).replicas(replicas)
                        .config(TopicConfig.CLEANUP_POLICY_CONFIG, TopicConfig.CLEANUP_POLICY_DELETE)
                        .config(TopicConfig.RETENTION_MS_CONFIG, RETENCION_14_DIAS)
                        .config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, isr)
                        .build());
    }

    // ---------------------------------------------------------------- serialización

    /** ObjectMapper de Kafka: Instant como ISO-8601, LocalDate como "yyyy-MM-dd", tolerante a campos nuevos. */
    private static ObjectMapper objectMapperKafka(ObjectMapper base) {
        return base.copy()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    private static JsonSerializer<Object> serializadorJson(ObjectMapper base) {
        // Sin headers de tipo (los paquetes difieren entre servicios): lo fija la propiedad
        // spring.json.add.type.headers=false. JsonSerializer no admite setter + propiedades a la vez.
        return new JsonSerializer<>(objectMapperKafka(base));
    }

    /** Reemplaza el JsonSerializer por defecto del productor (fechas como números) por el del contrato. */
    @Bean
    @SuppressWarnings({"unchecked", "rawtypes"})
    public DefaultKafkaProducerFactoryCustomizer serializadorJsonDelContrato(ObjectMapper objectMapper) {
        return factory -> ((DefaultKafkaProducerFactory) factory).setValueSerializer(serializadorJson(objectMapper));
    }

    // ---------------------------------------------------------------- errores y DLT

    /**
     * Template del recoverer: debe poder republicar tanto objetos (fallos de procesamiento) como
     * los bytes crudos de un mensaje que no se pudo deserializar.
     */
    private KafkaTemplate<String, Object> templateDlt(KafkaProperties propiedades, SslBundles ssl,
                                                      ObjectMapper objectMapper) {
        Map<String, Object> config = propiedades.buildProducerProperties(ssl);
        config.put(ProducerConfig.CLIENT_ID_CONFIG, propiedades.getClientId() + "-dlt");
        config.put(JsonSerializer.ADD_TYPE_INFO_HEADERS, false);
        Map<Class<?>, Serializer<?>> porTipo = new LinkedHashMap<>();
        porTipo.put(byte[].class, new ByteArraySerializer());
        porTipo.put(Object.class, serializadorJson(objectMapper));
        DefaultKafkaProducerFactory<String, Object> factory = new DefaultKafkaProducerFactory<>(
                config, new StringSerializer(), new DelegatingByTypeSerializer(porTipo, true));
        this.factoryDlt = factory;
        return new KafkaTemplate<>(factory);
    }

    /**
     * Al cerrar el contexto (los listener containers ya se detuvieron, por ser SmartLifecycle) se
     * cierra el productor del DLT: hace flush de lo pendiente y no queda reconectándose.
     */
    @Override
    public void destroy() {
        DefaultKafkaProducerFactory<String, Object> factory = this.factoryDlt;
        if (factory != null) {
            factory.destroy();
            this.factoryDlt = null;
            log.debug("[KAFKA] Productor del DLT cerrado");
        }
    }

    /**
     * Error handler del listener principal (Spring Boot lo asigna a kafkaListenerContainerFactory).
     * Transitorio → reintento con backoff exponencial; inválido → directo al DLT.
     */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaProperties propiedades,
                                                 ObjectProvider<SslBundles> sslBundles,
                                                 ObjectMapper objectMapper,
                                                 @Value("${app.kafka.reintentos.intervalo-inicial-ms:1000}") long intervaloInicial,
                                                 @Value("${app.kafka.reintentos.multiplicador:2.0}") double multiplicador,
                                                 @Value("${app.kafka.reintentos.maximo:3}") int maximo) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
                templateDlt(propiedades, sslBundles.getIfAvailable(), objectMapper),
                (registro, ex) -> {
                    log.warn("[KAFKA] {} p{}@{} → {}{} tras agotar reintentos o por error no reintentable: {}",
                            registro.topic(), registro.partition(), registro.offset(),
                            registro.topic(), KafkaTopics.SUFIJO_DLT, causaRaiz(ex));
                    return new TopicPartition(registro.topic() + KafkaTopics.SUFIJO_DLT, registro.partition());
                });

        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(maximo);
        backOff.setInitialInterval(intervaloInicial);
        backOff.setMultiplier(multiplicador);
        backOff.setMaxInterval(30_000L);

        DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(
                ValidationException.class,          // incluye ConstraintViolationException
                DeserializationException.class,
                MessageConversionException.class,
                ConversionException.class,
                IllegalArgumentException.class);
        return handler;
    }

    /** Factory del listener del DLT: valor como String (puede no ser JSON válido) y sin recoverer. */
    @Bean
    public ConcurrentKafkaListenerContainerFactory<String, String> dltListenerContainerFactory(
            KafkaProperties propiedades, ObjectProvider<SslBundles> sslBundles) {
        Map<String, Object> config = propiedades.buildConsumerProperties(sslBundles.getIfAvailable());
        config.put(ConsumerConfig.GROUP_ID_CONFIG, KafkaTopics.GRUPO_DLT);
        config.put(ConsumerConfig.CLIENT_ID_CONFIG, propiedades.getClientId() + "-dlt");
        config.remove(ErrorHandlingDeserializer.VALUE_DESERIALIZER_CLASS);
        config.remove(JsonDeserializer.VALUE_DEFAULT_TYPE);
        config.remove(JsonDeserializer.USE_TYPE_INFO_HEADERS);
        config.remove(JsonDeserializer.TRUSTED_PACKAGES);

        ConcurrentKafkaListenerContainerFactory<String, String> factory = new ConcurrentKafkaListenerContainerFactory<>();
        factory.setConsumerFactory(new DefaultKafkaConsumerFactory<>(config, new StringDeserializer(), new StringDeserializer()));
        factory.setConcurrency(1);
        factory.getContainerProperties().setAckMode(ContainerProperties.AckMode.RECORD);
        factory.getContainerProperties().setMissingTopicsFatal(false);
        // Si falla el log del DLT no hay a dónde mandarlo: se registra y se confirma (sin reintentos).
        factory.setCommonErrorHandler(new DefaultErrorHandler(new FixedBackOff(0L, 0L)));
        return factory;
    }

    private static String causaRaiz(Throwable ex) {
        Throwable t = ex;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }
}
