package com.areasverdes.metricas.messaging.kafka;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.dto.MensajeDlt;
import com.areasverdes.metricas.service.MetricasService;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.stereotype.Component;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

/**
 * Lee los Dead Letter Topics en el grupo {@code metricas-dlt}: loguea el mensaje con la causa que
 * dejó el DeadLetterPublishingRecoverer en los headers y lo registra para mostrarlo en el panel.
 * No reprocesa: un mensaje en el DLT necesita revisión humana (o un fix y re-publicación).
 * <p>
 * Los DLT son compartidos: ms-areas (grupo areas-reportes-sync) y ms-reportes (reportes-auditoria) también
 * publican en ellos lo que rechazan, así que un mismo mensaje inválido aparece una vez por cada grupo que
 * lo leyó. Por eso se registra el grupo de origen (header kafka_dlt-original-consumer-group) y el panel
 * cuenta aparte los de este grupo.
 */
@Component
@ConditionalOnProperty(prefix = "app.kafka", name = "habilitado", havingValue = "true", matchIfMissing = true)
public class DltListener {

    private static final Logger log = LoggerFactory.getLogger(DltListener.class);
    static final int MAX_LARGO_VALOR = 500;

    private final MetricasService metricasService;

    public DltListener(MetricasService metricasService) {
        this.metricasService = metricasService;
    }

    @KafkaListener(id = "metricas-dlt",
            topics = {KafkaTopicos.REPORTES_EVENTOS_DLT, KafkaTopicos.MANTENIMIENTOS_EVENTOS_DLT},
            groupId = KafkaTopicos.GRUPO_DLT,
            containerFactory = "dltKafkaListenerContainerFactory")
    public void alRecibir(ConsumerRecord<String, String> registro) {
        try (ContextoMdc ignored = ContextoMdc.de(registro)) {
            MensajeDlt mensaje = new MensajeDlt(
                    registro.topic(),
                    texto(registro, KafkaHeaders.DLT_ORIGINAL_TOPIC),
                    entero(registro, KafkaHeaders.DLT_ORIGINAL_PARTITION),
                    largo(registro, KafkaHeaders.DLT_ORIGINAL_OFFSET),
                    texto(registro, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP),
                    registro.key(),
                    texto(registro, KafkaHeaders.DLT_EXCEPTION_FQCN),
                    texto(registro, KafkaHeaders.DLT_EXCEPTION_MESSAGE),
                    recortar(registro.value()),
                    Instant.now());
            log.error("[KAFKA-DLT] Mensaje en {} (origen {} partición={} offset={} grupo={} key={}) excepción={} causa={} valor={}",
                    mensaje.topicoDlt(), mensaje.topicoOriginal(), mensaje.particionOriginal(), mensaje.offsetOriginal(),
                    mensaje.grupoOriginal(), mensaje.key(), mensaje.excepcion(), mensaje.causa(), mensaje.valor());
            metricasService.registrarMensajeDlt(mensaje);
        }
    }

    private static Header header(ConsumerRecord<?, ?> registro, String nombre) {
        return registro.headers().lastHeader(nombre);
    }

    private static String texto(ConsumerRecord<?, ?> registro, String nombre) {
        Header header = header(registro, nombre);
        return header == null || header.value() == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static Integer entero(ConsumerRecord<?, ?> registro, String nombre) {
        Header header = header(registro, nombre);
        return header == null || header.value() == null || header.value().length != Integer.BYTES
                ? null : ByteBuffer.wrap(header.value()).getInt();
    }

    private static Long largo(ConsumerRecord<?, ?> registro, String nombre) {
        Header header = header(registro, nombre);
        return header == null || header.value() == null || header.value().length != Long.BYTES
                ? null : ByteBuffer.wrap(header.value()).getLong();
    }

    static String recortar(String valor) {
        if (valor == null || valor.length() <= MAX_LARGO_VALOR) {
            return valor;
        }
        return valor.substring(0, MAX_LARGO_VALOR) + "…";
    }
}
