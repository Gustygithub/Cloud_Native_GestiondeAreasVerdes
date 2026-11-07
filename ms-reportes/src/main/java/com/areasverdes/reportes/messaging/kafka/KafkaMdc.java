package com.areasverdes.reportes.messaging.kafka;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.MDC;

/**
 * Pone en el MDC los datos del registro Kafka que se está procesando (eventId, topic, partition,
 * offset, key) para que todo log del procesamiento quede correlacionado. Se usa con
 * try-with-resources: al cerrar se limpian las claves.
 */
final class KafkaMdc implements AutoCloseable {

    static final String EVENT_ID = "eventId";
    static final String TOPIC = "topic";
    static final String PARTITION = "partition";
    static final String OFFSET = "offset";
    static final String KEY = "key";

    private KafkaMdc() {
    }

    static KafkaMdc de(ConsumerRecord<?, ?> record, String eventId) {
        MDC.put(TOPIC, record.topic());
        MDC.put(PARTITION, String.valueOf(record.partition()));
        MDC.put(OFFSET, String.valueOf(record.offset()));
        MDC.put(KEY, record.key() == null ? "" : String.valueOf(record.key()));
        if (eventId != null) {
            MDC.put(EVENT_ID, eventId);
        }
        return new KafkaMdc();
    }

    @Override
    public void close() {
        MDC.remove(EVENT_ID);
        MDC.remove(TOPIC);
        MDC.remove(PARTITION);
        MDC.remove(OFFSET);
        MDC.remove(KEY);
    }
}
