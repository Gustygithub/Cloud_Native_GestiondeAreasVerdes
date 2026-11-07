package com.areasverdes.metricas.config;

import com.areasverdes.metricas.dto.MantenimientoKafkaEvent;
import com.areasverdes.metricas.dto.ReporteKafkaEvent;
import com.areasverdes.metricas.exception.EventoInvalidoException;
import com.areasverdes.metricas.messaging.kafka.AsignacionParticiones;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.validation.ConstraintViolationException;
import jakarta.validation.ValidationException;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArraySerializer;
import org.apache.kafka.common.serialization.Deserializer;
import org.apache.kafka.common.serialization.Serializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.apache.kafka.clients.consumer.ConsumerRebalanceListener;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.kafka.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.DelegatingByTypeSerializer;
import org.springframework.kafka.support.serializer.DeserializationException;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.kafka.support.serializer.JsonDeserializer;
import org.springframework.kafka.support.serializer.JsonSerializer;
import org.springframework.util.backoff.ExponentialBackOff;
import org.springframework.util.backoff.FixedBackOff;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Productor, consumidores y manejo de errores de Kafka según el contrato compartido.
 *
 * <ul>
 *   <li>Productor: key String, value JSON sin headers de tipo (los paquetes de los DTO difieren entre
 *       servicios). El mismo template acepta byte[] (mensaje inválido de la demo y reenvío al DLT de
 *       mensajes que no se pudieron deserializar).</li>
 *   <li>Consumidores: ErrorHandlingDeserializer delegando a JsonDeserializer con el DTO local como tipo
 *       por defecto; un JSON roto no tumba el listener, se convierte en DeserializationException.</li>
 *   <li>Errores: DefaultErrorHandler con ExponentialBackOff (1 s, x2, máx. 3 reintentos) y luego
 *       DeadLetterPublishingRecoverer a {@code <tópico>.DLT} en la MISMA partición. Los errores de
 *       payload (validación, deserialización) no se reintentan: van directo al DLT.</li>
 * </ul>
 * Las propiedades de cliente (acks, idempotencia, isolation.level, etc.) salen de spring.kafka.* en application.yml.
 */
@Configuration
@EnableConfigurationProperties(MetricasKafkaProperties.class)
public class KafkaConfig {

    private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

    static final String PAQUETES_CONFIABLES = "com.areasverdes.*";

    private final KafkaProperties kafkaProperties;
    private final MetricasKafkaProperties propiedades;
    private final ObjectMapper objectMapper;

    public KafkaConfig(KafkaProperties kafkaProperties, MetricasKafkaProperties propiedades, ObjectMapper objectMapper) {
        this.kafkaProperties = kafkaProperties;
        this.propiedades = propiedades;
        // Instant como ISO-8601, LocalDate como yyyy-MM-dd y tolerancia a campos desconocidos.
        this.objectMapper = objectMapper.copy()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    }

    // ------------------------------------------------------------------ productor

    @Bean
    public ProducerFactory<String, Object> kafkaProducerFactory() {
        Map<String, Object> config = kafkaProperties.buildProducerProperties(null);
        JsonSerializer<Object> json = new JsonSerializer<>(objectMapper);
        json.setAddTypeInfo(false);

        // byte[] se envía tal cual; cualquier otro objeto se serializa a JSON.
        Map<Class<?>, Serializer<?>> porTipo = new LinkedHashMap<>();
        porTipo.put(byte[].class, new ByteArraySerializer());
        porTipo.put(Object.class, json);
        DelegatingByTypeSerializer valor = new DelegatingByTypeSerializer(porTipo, true);

        @SuppressWarnings({"unchecked", "rawtypes"})
        Serializer<Object> serializadorValor = (Serializer) valor;
        // configureSerializers=false: los serializadores ya vienen configurados por código.
        return new DefaultKafkaProducerFactory<>(config, new StringSerializer(), serializadorValor, false);
    }

    @Bean
    public KafkaTemplate<String, Object> kafkaTemplate(ProducerFactory<String, Object> kafkaProducerFactory) {
        return new KafkaTemplate<>(kafkaProducerFactory);
    }

    // ------------------------------------------------------------------ errores

    /**
     * Reintentos con backoff exponencial y, al agotarse (o si el error es de payload), envío al DLT
     * conservando la partición de origen (los DLT tienen la misma cantidad de particiones).
     */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, Object> kafkaTemplate) {
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaTemplate,
                (registro, excepcion) -> {
                    log.warn("[KAFKA-DLT] Enviando a {}{} partición={} offset={} causa={}",
                            registro.topic(), KafkaTopicos.SUFIJO_DLT, registro.partition(), registro.offset(),
                            causaRaiz(excepcion));
                    return new TopicPartition(registro.topic() + KafkaTopicos.SUFIJO_DLT, registro.partition());
                });

        MetricasKafkaProperties.Reintentos reintentos = propiedades.reintentos();
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(reintentos.maximo());
        backOff.setInitialInterval(reintentos.intervaloInicialMs());
        backOff.setMultiplier(reintentos.multiplicador());
        backOff.setMaxInterval(ExponentialBackOff.DEFAULT_MAX_INTERVAL);

        DefaultErrorHandler manejador = new DefaultErrorHandler(recoverer, backOff);
        manejador.addNotRetryableExceptions(
                ValidationException.class,
                ConstraintViolationException.class,
                DeserializationException.class,
                org.springframework.messaging.converter.MessageConversionException.class,
                org.springframework.kafka.support.converter.ConversionException.class,
                EventoInvalidoException.class,
                IllegalArgumentException.class);
        manejador.setRetryListeners((registro, excepcion, intento) ->
                log.warn("[KAFKA] Falló el procesamiento (intento {}) tópico={} partición={} offset={}: {}",
                        intento, registro.topic(), registro.partition(), registro.offset(), causaRaiz(excepcion)));
        return manejador;
    }

    // ------------------------------------------------------------------ consumidores

    /**
     * Los consumidores de eventos avisan sus rebalanceos a {@link AsignacionParticiones} (si Kafka está
     * habilitado): así cada instancia sabe de qué parte de qué área es dueña para publicar el snapshot.
     */
    @Bean
    public ConcurrentKafkaListenerContainerFactory<Object, Object> reportesKafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer, DefaultErrorHandler kafkaErrorHandler,
            ObjectProvider<AsignacionParticiones> asignacion) {
        return fabricaDeEventos(configurer, kafkaErrorHandler, ReporteKafkaEvent.class, asignacion.getIfAvailable());
    }

    @Bean
    public ConcurrentKafkaListenerContainerFactory<Object, Object> mantenimientosKafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer, DefaultErrorHandler kafkaErrorHandler,
            ObjectProvider<AsignacionParticiones> asignacion) {
        return fabricaDeEventos(configurer, kafkaErrorHandler, MantenimientoKafkaEvent.class, asignacion.getIfAvailable());
    }

    /**
     * Fábrica de los listeners de DLT: el valor se lee como String (puede ser un JSON roto) y un fallo
     * aquí solo se reintenta 2 veces y se loguea (no hay DLT del DLT).
     */
    @Bean
    public ConcurrentKafkaListenerContainerFactory<Object, Object> dltKafkaListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer) {
        ConcurrentKafkaListenerContainerFactory<Object, Object> fabrica = new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(fabrica, consumerFactory(new StringDeserializer()));
        fabrica.setConcurrency(1);
        fabrica.setCommonErrorHandler(new DefaultErrorHandler(new FixedBackOff(1000L, 2L)));
        return fabrica;
    }

    private <T> ConcurrentKafkaListenerContainerFactory<Object, Object> fabricaDeEventos(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer, DefaultErrorHandler manejador, Class<T> tipo,
            ConsumerRebalanceListener rebalanceo) {
        JsonDeserializer<T> json = new JsonDeserializer<>(tipo, objectMapper, false);
        json.addTrustedPackages(PAQUETES_CONFIABLES);
        ConcurrentKafkaListenerContainerFactory<Object, Object> fabrica = new ConcurrentKafkaListenerContainerFactory<>();
        configurer.configure(fabrica, consumerFactory(new ErrorHandlingDeserializer<>(json)));
        fabrica.setCommonErrorHandler(manejador);
        if (rebalanceo != null) {
            fabrica.getContainerProperties().setConsumerRebalanceListener(rebalanceo);
        }
        return fabrica;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private ConsumerFactory<Object, Object> consumerFactory(Deserializer<?> deserializadorValor) {
        Map<String, Object> config = kafkaProperties.buildConsumerProperties(null);
        // configureDeserializers=false: los deserializadores ya vienen configurados por código.
        return new DefaultKafkaConsumerFactory(config, new StringDeserializer(), deserializadorValor, false);
    }

    static String causaRaiz(Throwable excepcion) {
        Throwable actual = excepcion;
        while (actual.getCause() != null && actual.getCause() != actual) {
            actual = actual.getCause();
        }
        return actual.getClass().getSimpleName() + ": " + actual.getMessage();
    }
}
