package com.areasverdes.areas.messaging.kafka;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * Consumidor del DLT "areasverdes.reportes.eventos.DLT" (grupo areas-dlt). Lee el valor como
 * texto (puede ser JSON inválido) y registra el mensaje junto con la causa que dejó
 * DeadLetterPublishingRecoverer en los headers. No reprocesa: el DLT es para diagnóstico.
 */
@Component
@ConditionalOnProperty(name = "app.kafka.habilitado", havingValue = "true", matchIfMissing = true)
public class ReporteDltListener {

    private static final Logger log = LoggerFactory.getLogger(ReporteDltListener.class);

    @KafkaListener(id = "areas-dlt-listener",
            topics = KafkaTopics.REPORTES_EVENTOS_DLT,
            groupId = KafkaTopics.GRUPO_DLT,
            containerFactory = "dltListenerContainerFactory")
    public void alRecibir(ConsumerRecord<String, String> registro) {
        MDC.put("kafkaTopic", registro.topic());
        MDC.put("kafkaParticion", String.valueOf(registro.partition()));
        MDC.put("kafkaOffset", String.valueOf(registro.offset()));
        try {
            log.error("[KAFKA DLT] Mensaje fallido: origen={} p{}@{} key={} causa={}: {} | payload={}",
                    texto(registro, KafkaHeaders.DLT_ORIGINAL_TOPIC),
                    entero(registro, KafkaHeaders.DLT_ORIGINAL_PARTITION),
                    largo(registro, KafkaHeaders.DLT_ORIGINAL_OFFSET),
                    registro.key(),
                    texto(registro, KafkaHeaders.DLT_EXCEPTION_FQCN),
                    texto(registro, KafkaHeaders.DLT_EXCEPTION_MESSAGE),
                    registro.value());
        } finally {
            MDC.remove("kafkaTopic");
            MDC.remove("kafkaParticion");
            MDC.remove("kafkaOffset");
        }
    }

    private static byte[] header(ConsumerRecord<?, ?> registro, String nombre) {
        Header h = registro.headers().lastHeader(nombre);
        return h == null ? null : h.value();
    }

    private static String texto(ConsumerRecord<?, ?> registro, String nombre) {
        byte[] valor = header(registro, nombre);
        return valor == null ? "?" : new String(valor, StandardCharsets.UTF_8);
    }

    private static String entero(ConsumerRecord<?, ?> registro, String nombre) {
        byte[] valor = header(registro, nombre);
        return valor == null || valor.length != Integer.BYTES ? "?" : String.valueOf(ByteBuffer.wrap(valor).getInt());
    }

    private static String largo(ConsumerRecord<?, ?> registro, String nombre) {
        byte[] valor = header(registro, nombre);
        return valor == null || valor.length != Long.BYTES ? "?" : String.valueOf(ByteBuffer.wrap(valor).getLong());
    }
}
