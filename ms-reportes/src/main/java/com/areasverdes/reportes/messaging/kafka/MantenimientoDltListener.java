package com.areasverdes.reportes.messaging.kafka;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.header.Headers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Lee {@value KafkaTopics#MANTENIMIENTOS_EVENTOS_DLT} (group {@value KafkaTopics#GRUPO_DLT}) y solo
 * registra en el log la causa del fallo con los headers que agrega DeadLetterPublishingRecoverer.
 * El valor se lee como texto plano (puede no ser JSON válido: fallos de deserialización).
 */
@Component
@ConditionalOnProperty(prefix = "app.kafka", name = "habilitado", havingValue = "true", matchIfMissing = true)
public class MantenimientoDltListener {

    private static final Logger log = LoggerFactory.getLogger(MantenimientoDltListener.class);

    @KafkaListener(id = "reportes-dlt-mantenimientos",
            topics = KafkaTopics.MANTENIMIENTOS_EVENTOS_DLT,
            groupId = KafkaTopics.GRUPO_DLT,
            containerFactory = "kafkaDltListenerContainerFactory")
    public void registrar(ConsumerRecord<String, String> record) {
        Headers headers = record.headers();
        try (KafkaMdc ignored = KafkaMdc.de(record, null)) {
            log.warn("[Kafka DLT] Mensaje muerto en {} partición {} offset {} (key={}). Origen: {}-{}@{}. "
                            + "Excepción: {} (causa raíz: {}): {}. Payload: {}",
                    record.topic(), record.partition(), record.offset(), record.key(),
                    texto(headers, KafkaHeaders.DLT_ORIGINAL_TOPIC),
                    entero(headers, KafkaHeaders.DLT_ORIGINAL_PARTITION),
                    largo(headers, KafkaHeaders.DLT_ORIGINAL_OFFSET),
                    texto(headers, KafkaHeaders.DLT_EXCEPTION_FQCN),
                    texto(headers, KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN),
                    texto(headers, KafkaHeaders.DLT_EXCEPTION_MESSAGE),
                    record.value());
        }
    }

    static String texto(Headers headers, String nombre) {
        Header h = headers.lastHeader(nombre);
        return h == null || h.value() == null ? "?" : new String(h.value(), StandardCharsets.UTF_8);
    }

    static String entero(Headers headers, String nombre) {
        Header h = headers.lastHeader(nombre);
        return h == null || h.value() == null || h.value().length != Integer.BYTES
                ? "?" : String.valueOf(ByteBuffer.wrap(h.value()).getInt());
    }

    static String largo(Headers headers, String nombre) {
        Header h = headers.lastHeader(nombre);
        return h == null || h.value() == null || h.value().length != Long.BYTES
                ? "?" : String.valueOf(ByteBuffer.wrap(h.value()).getLong());
    }
}
