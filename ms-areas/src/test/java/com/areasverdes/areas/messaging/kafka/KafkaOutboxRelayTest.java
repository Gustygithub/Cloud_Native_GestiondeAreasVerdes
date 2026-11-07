package com.areasverdes.areas.messaging.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Relay del outbox de Kafka: borra solo con ack, reintenta con backoff y respeta el orden por área. */
class KafkaOutboxRelayTest {

    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    private KafkaOutboxEventoRepository repository;
    private KafkaTemplate<String, Object> kafkaTemplate;
    private KafkaOutboxRelay relay;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        repository = mock(KafkaOutboxEventoRepository.class);
        kafkaTemplate = mock(KafkaTemplate.class);
        relay = new KafkaOutboxRelay(repository, kafkaTemplate, objectMapper, true, 1000, 60000);
    }

    private KafkaOutboxEvento fila(long id, String clave) throws Exception {
        MantenimientoKafkaEvent e = new MantenimientoKafkaEvent(UUID.randomUUID().toString(),
                MantenimientoKafkaEvent.MANTENIMIENTO_INICIADO, Instant.now(), 1, KafkaTopics.ORIGEN,
                id, Long.valueOf(clave), null, null, null, List.of());
        KafkaOutboxEvento f = new KafkaOutboxEvento(KafkaTopics.MANTENIMIENTOS_EVENTOS, clave, e.eventId(), e.tipo(),
                objectMapper.writeValueAsString(e));
        ReflectionTestUtils.setField(f, "id", id);
        return f;
    }

    private static CompletableFuture<SendResult<String, Object>> ack() {
        RecordMetadata meta = new RecordMetadata(new TopicPartition(KafkaTopics.MANTENIMIENTOS_EVENTOS, 0), 0, 0, 0, 0, 0);
        return CompletableFuture.completedFuture(new SendResult<>(new ProducerRecord<>(KafkaTopics.MANTENIMIENTOS_EVENTOS, "x"), meta));
    }

    @Test
    void conAckBorraLaFila() throws Exception {
        when(repository.findTop200ByOrderByIdAsc()).thenReturn(List.of(fila(1, "2")));
        when(kafkaTemplate.send(eq(KafkaTopics.MANTENIMIENTOS_EVENTOS), eq("2"), any())).thenReturn(ack());

        relay.procesar();

        verify(repository).deleteById(1L);
        assertThat(relay.getFallosDeEnvio()).isZero();
    }

    @Test
    void sinAckConservaLaFilaConBackoffYBloqueaLosSiguientesDeLaMismaArea() throws Exception {
        KafkaOutboxEvento primero = fila(1, "2");
        KafkaOutboxEvento segundoMismaArea = fila(2, "2");
        KafkaOutboxEvento otraArea = fila(3, "3");
        when(repository.findTop200ByOrderByIdAsc()).thenReturn(List.of(primero, segundoMismaArea, otraArea));
        when(kafkaTemplate.send(anyString(), eq("2"), any()))
                .thenReturn(CompletableFuture.failedFuture(new TimeoutException("clúster caído")));
        when(kafkaTemplate.send(anyString(), eq("3"), any())).thenReturn(ack());

        relay.procesar();

        // El fallido queda (no se pierde) con su intento y la hora del próximo reintento.
        verify(repository, never()).deleteById(1L);
        verify(repository).save(primero);
        assertThat(primero.getIntentos()).isEqualTo(1);
        assertThat(primero.getUltimoError()).contains("clúster caído");
        assertThat(primero.getProximoIntentoEn()).isAfter(Instant.now());
        // Orden por área: el segundo del área 2 ni se intenta; el área 3 no se bloquea.
        verify(kafkaTemplate, times(1)).send(anyString(), eq("2"), any());
        verify(repository, never()).deleteById(2L);
        verify(repository).deleteById(3L);
        assertThat(relay.getFallosDeEnvio()).isEqualTo(1);
    }

    @Test
    void enBackoffNoSeReintentaTodavia() throws Exception {
        KafkaOutboxEvento f = fila(1, "2");
        f.registrarFallo("error previo", Instant.now().plusSeconds(30));
        when(repository.findTop200ByOrderByIdAsc()).thenReturn(List.of(f));

        relay.procesar();

        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
        verify(repository, never()).deleteById(any());
    }
}
