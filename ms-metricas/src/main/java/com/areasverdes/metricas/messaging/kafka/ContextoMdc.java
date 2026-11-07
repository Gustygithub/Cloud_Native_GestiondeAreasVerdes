package com.areasverdes.metricas.messaging.kafka;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;

/**
 * Pone en el MDC de logback los datos del mensaje en curso (tópico, partición, offset, key y eventId)
 * para que cada línea de log del procesamiento quede correlacionada. Se usa con try-with-resources.
 */
final class ContextoMdc implements AutoCloseable {

    static final String TOPICO = "kafkaTopico";
    static final String PARTICION = "kafkaParticion";
    static final String OFFSET = "kafkaOffset";
    static final String KEY = "kafkaKey";
    static final String EVENT_ID = "eventId";

    private ContextoMdc(ConsumerRecord<?, ?> registro) {
        MDC.put(TOPICO, registro.topic());
        MDC.put(PARTICION, String.valueOf(registro.partition()));
        MDC.put(OFFSET, String.valueOf(registro.offset()));
        MDC.put(KEY, String.valueOf(registro.key()));
    }

    static ContextoMdc de(ConsumerRecord<?, ?> registro) {
        return new ContextoMdc(registro);
    }

    ContextoMdc conEventId(String eventId) {
        MDC.put(EVENT_ID, eventId);
        return this;
    }

    @Override
    public void close() {
        MDC.remove(TOPICO);
        MDC.remove(PARTICION);
        MDC.remove(OFFSET);
        MDC.remove(KEY);
        MDC.remove(EVENT_ID);
    }
}
