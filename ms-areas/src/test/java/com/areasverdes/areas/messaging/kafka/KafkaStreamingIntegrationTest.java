package com.areasverdes.areas.messaging.kafka;

import com.areasverdes.areas.dto.MantenimientoRequest;
import com.areasverdes.areas.entity.EstadisticaArea;
import com.areasverdes.areas.entity.Mantenimiento;
import com.areasverdes.areas.repository.EstadisticaAreaRepository;
import com.areasverdes.areas.repository.EventoProcesadoRepository;
import com.areasverdes.areas.service.EstadisticaAreaService;
import com.areasverdes.areas.service.MantenimientoService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

/**
 * Integración real con un broker Kafka EMBEBIDO (sin Docker): tópicos creados por KafkaConfig con
 * 1 réplica, listener areas-reportes-sync, DefaultErrorHandler → DLT y productor de mantenimientos.
 * RabbitMQ y Azure siguen simulados (mocks), igual que en el resto de los tests de contexto.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:areas_kafka;DB_CLOSE_DELAY=-1",
        "app.kafka.habilitado=true",
        "app.kafka.topicos.replicas=1",
        "app.kafka.topicos.min-isr=1",
        "app.kafka.reintentos.intervalo-inicial-ms=100"
})
@EmbeddedKafka(count = 1, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@DirtiesContext
class KafkaStreamingIntegrationTest {

    private static final Duration ESPERA = Duration.ofSeconds(30);

    @MockBean private RabbitTemplate rabbitTemplate;
    @MockBean private JwtDecoder jwtDecoder;

    @Autowired private EmbeddedKafkaBroker broker;
    @Autowired private EstadisticaAreaRepository estadisticaAreaRepository;
    @Autowired private EventoProcesadoRepository eventoProcesadoRepository;
    @Autowired private MantenimientoService mantenimientoService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private KafkaOutboxEventoRepository kafkaOutboxRepository;
    @Autowired private TransactionTemplate transactionTemplate;
    @SpyBean private EstadisticaAreaService estadisticaAreaService;

    private Producer<String, String> productor;
    private final List<Consumer<String, String>> consumidores = new ArrayList<>();

    @BeforeEach
    void crearProductor() {
        Map<String, Object> props = KafkaTestUtils.producerProps(broker);
        // KafkaProducer directo (no DefaultKafkaProducerFactory, que cachea un CloseSafeProducer
        // cuyo close() no cierra el físico): así no queda reconectándose al broker ya apagado.
        productor = new KafkaProducer<>(props, new StringSerializer(), new StringSerializer());
    }

    @AfterEach
    void cerrar() {
        productor.close(Duration.ofSeconds(5));
        consumidores.forEach(c -> c.close(Duration.ofSeconds(5)));
        consumidores.clear();
    }

    private Consumer<String, String> consumidorDe(String topico) {
        Map<String, Object> props = KafkaTestUtils.consumerProps("test-" + UUID.randomUUID(), "false", broker);
        Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(props,
                new StringDeserializer(), new StringDeserializer()).createConsumer();
        // Los tópicos los crea KafkaConfig (no @EmbeddedKafka): suscripción normal; con
        // auto.offset.reset=earliest se leen también los mensajes enviados antes de la asignación.
        consumer.subscribe(List.of(topico));
        consumidores.add(consumer);
        return consumer;
    }

    private String eventoReporte(String eventId, String tipo, long areaId, String anterior, String nuevo) {
        return eventoReporte(eventId, "ms-reportes", tipo, areaId, anterior, nuevo);
    }

    private String eventoReporte(String eventId, String origen, String tipo, long areaId, String anterior, String nuevo) {
        return """
                {"eventId":"%s","tipo":"%s","occurredAt":"%s","schemaVersion":1,"origen":"%s",
                 "reporteId":501,"areaVerdeId":%d,"areaNombre":"Parque Bicentenario","categoria":"PODA",
                 "estadoAnterior":%s,"estadoNuevo":"%s","campoFuturo":"se ignora"}
                """.formatted(eventId, tipo, Instant.now(), origen, areaId,
                anterior == null ? "null" : "\"" + anterior + "\"", nuevo);
    }

    /** Espera a que el grupo areas-reportes-sync confirme el offset del registro (ack RECORD). */
    private void esperarOffsetConfirmado(RecordMetadata metadata) {
        await().atMost(ESPERA).untilAsserted(() -> {
            OffsetAndMetadata confirmado = KafkaTestUtils.getCurrentOffset(broker.getBrokersAsString(),
                    KafkaTopics.GRUPO_REPORTES_SYNC, metadata.topic(), metadata.partition());
            assertThat(confirmado).isNotNull();
            assertThat(confirmado.offset()).isGreaterThan(metadata.offset());
        });
    }

    private void assertSinMensajesEnDlt(Consumer<String, String> dlt, String eventId) {
        List<ConsumerRecord<String, String>> enDlt = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            KafkaTestUtils.getRecords(dlt, Duration.ofMillis(500)).forEach(enDlt::add);
        }
        assertThat(enDlt).noneMatch(r -> r.value().contains(eventId));
    }

    @Test
    void eventoDeReporteActualizaLaEstadisticaDeFormaIdempotente() throws Exception {
        String creado = UUID.randomUUID().toString();
        productor.send(new ProducerRecord<>(KafkaTopics.REPORTES_EVENTOS, "2",
                eventoReporte(creado, ReporteKafkaEvent.REPORTE_CREADO, 2, null, "PENDIENTE"))).get();
        // Reentrega del mismo evento (at-least-once) y luego la resolución: misma key → mismo orden.
        productor.send(new ProducerRecord<>(KafkaTopics.REPORTES_EVENTOS, "2",
                eventoReporte(creado, ReporteKafkaEvent.REPORTE_CREADO, 2, null, "PENDIENTE"))).get();
        String resuelto = UUID.randomUUID().toString();
        productor.send(new ProducerRecord<>(KafkaTopics.REPORTES_EVENTOS, "2",
                eventoReporte(resuelto, ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, 2, "EN_MANTENIMIENTO", "RESUELTO"))).get();

        await().atMost(ESPERA).untilAsserted(() -> {
            EstadisticaArea e = estadisticaAreaRepository.findById(2L).orElseThrow();
            assertThat(e.getReportesResueltosTotal()).isEqualTo(1);
            assertThat(e.getReportesRecibidosTotal()).isEqualTo(1);
            assertThat(e.getUltimoEventoId()).isEqualTo(resuelto);
        });
        assertThat(eventoProcesadoRepository.existsById(creado)).isTrue();
    }

    @Test
    void eventoDeAreaInexistenteSeConfirmaSinEstadisticaNiIdempotenciaNiDlt() throws Exception {
        Consumer<String, String> dlt = consumidorDe(KafkaTopics.REPORTES_EVENTOS_DLT);
        String eventId = UUID.randomUUID().toString();
        RecordMetadata metadata = productor.send(new ProducerRecord<>(KafkaTopics.REPORTES_EVENTOS, "9999",
                eventoReporte(eventId, ReporteKafkaEvent.REPORTE_CREADO, 9999, null, "PENDIENTE"))).get();

        esperarOffsetConfirmado(metadata);
        assertThat(estadisticaAreaRepository.findById(9999L)).isEmpty();
        assertThat(eventoProcesadoRepository.existsById(eventId)).isFalse();
        assertSinMensajesEnDlt(dlt, eventId);
    }

    @Test
    void eventoDelSimuladorSeIgnoraAntesDeRegistrarIdempotencia() throws Exception {
        Consumer<String, String> dlt = consumidorDe(KafkaTopics.REPORTES_EVENTOS_DLT);
        String eventId = UUID.randomUUID().toString();
        // Área 1 existe: aun así el evento del simulador no debe tocar la estadística ni evento_procesado.
        long recibidosAntes = estadisticaAreaRepository.findById(1L)
                .map(EstadisticaArea::getReportesRecibidosTotal).orElse(0L);
        RecordMetadata simulado = productor.send(new ProducerRecord<>(KafkaTopics.REPORTES_EVENTOS, "9001",
                eventoReporte(eventId, "simulador", ReporteKafkaEvent.REPORTE_CREADO, 9001, null, "PENDIENTE"))).get();
        String eventIdArea1 = UUID.randomUUID().toString();
        RecordMetadata simuladoArea1 = productor.send(new ProducerRecord<>(KafkaTopics.REPORTES_EVENTOS, "1",
                eventoReporte(eventIdArea1, "simulador", ReporteKafkaEvent.REPORTE_CREADO, 1, null, "PENDIENTE"))).get();

        esperarOffsetConfirmado(simulado);
        esperarOffsetConfirmado(simuladoArea1);
        assertThat(eventoProcesadoRepository.existsById(eventId)).isFalse();
        assertThat(eventoProcesadoRepository.existsById(eventIdArea1)).isFalse();
        assertThat(estadisticaAreaRepository.findById(9001L)).isEmpty();
        assertThat(estadisticaAreaRepository.findById(1L).map(EstadisticaArea::getReportesRecibidosTotal).orElse(0L))
                .isEqualTo(recibidosAntes);
        assertSinMensajesEnDlt(dlt, eventId);
    }

    @Test
    void eventoInvalidoYJsonCorruptoVanAlDltConservandoLaParticion() throws Exception {
        Consumer<String, String> dlt = consumidorDe(KafkaTopics.REPORTES_EVENTOS_DLT);

        // Falta reporteId (validación) → no reintentable → DLT, en la misma partición (4).
        String idInvalido = UUID.randomUUID().toString();
        String sinReporteId = """
                {"eventId":"%s","tipo":"REPORTE_CREADO","occurredAt":"%s","areaVerdeId":3,"estadoNuevo":"PENDIENTE"}
                """.formatted(idInvalido, Instant.now());
        productor.send(new ProducerRecord<>(KafkaTopics.REPORTES_EVENTOS, 4, "3", sinReporteId)).get();
        // JSON corrupto → DeserializationException (ErrorHandlingDeserializer) → DLT con los bytes crudos.
        productor.send(new ProducerRecord<>(KafkaTopics.REPORTES_EVENTOS, 1, "3", "{esto no es json")).get();

        // El DLT lo comparten varios tests: se miran solo los dos mensajes de este.
        List<ConsumerRecord<String, String>> recibidos = new ArrayList<>();
        await().atMost(ESPERA).untilAsserted(() -> {
            KafkaTestUtils.getRecords(dlt, Duration.ofMillis(500)).forEach(r -> {
                if (r.value().contains(idInvalido) || r.value().equals("{esto no es json")) {
                    recibidos.add(r);
                }
            });
            assertThat(recibidos).hasSize(2);
        });

        ConsumerRecord<String, String> invalido = recibidos.stream()
                .filter(r -> r.value().contains(idInvalido)).findFirst().orElseThrow();
        assertThat(invalido.partition()).isEqualTo(4);
        assertThat(header(invalido, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("reporteId");
        assertThat(header(invalido, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(KafkaTopics.REPORTES_EVENTOS);

        ConsumerRecord<String, String> corrupto = recibidos.stream()
                .filter(r -> r.value().equals("{esto no es json")).findFirst().orElseThrow();
        assertThat(corrupto.partition()).isEqualTo(1);
        assertThat(header(corrupto, KafkaHeaders.DLT_EXCEPTION_FQCN)).contains("DeserializationException");
    }

    @Test
    void errorTransitorioSeReintentaConBackoffYNoTerminaEnElDlt() throws Exception {
        Consumer<String, String> dlt = consumidorDe(KafkaTopics.REPORTES_EVENTOS_DLT);
        String eventId = UUID.randomUUID().toString();
        AtomicInteger intentos = new AtomicInteger();
        // Falla las 2 primeras veces (p.ej. BD momentáneamente caída) y luego se recupera.
        doAnswer(inv -> {
            ReporteKafkaEvent evento = inv.getArgument(0);
            if (eventId.equals(evento.eventId()) && intentos.incrementAndGet() <= 2) {
                throw new IllegalStateException("fallo transitorio simulado #" + intentos.get());
            }
            return inv.callRealMethod();
        }).when(estadisticaAreaService).procesar(any());

        productor.send(new ProducerRecord<>(KafkaTopics.REPORTES_EVENTOS, "3",
                eventoReporte(eventId, ReporteKafkaEvent.REPORTE_CREADO, 3, null, "PENDIENTE"))).get();

        await().atMost(ESPERA).untilAsserted(() -> {
            assertThat(estadisticaAreaRepository.findById(3L)).isPresent();
            assertThat(estadisticaAreaRepository.findById(3L).get().getUltimoEventoId()).isEqualTo(eventId);
        });
        assertThat(intentos.get()).isEqualTo(3); // 2 fallos + 1 éxito (dentro del máximo de 3 reintentos)
        assertThat(estadisticaAreaRepository.findById(3L).get().getReportesRecibidosTotal()).isEqualTo(1);

        // Recuperado tras reintentar: no debe haber llegado nada de este evento al DLT.
        List<ConsumerRecord<String, String>> enDlt = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            KafkaTestUtils.getRecords(dlt, Duration.ofMillis(500)).forEach(enDlt::add);
        }
        assertThat(enDlt).noneMatch(r -> r.value().contains(eventId));
    }

    @Test
    void eventoFueraDeContratoVaAlDlt() throws Exception {
        Consumer<String, String> dlt = consumidorDe(KafkaTopics.REPORTES_EVENTOS_DLT);
        String eventId = UUID.randomUUID().toString();
        // Estado en minúsculas: no es un valor del contrato → ConstraintViolation → DLT (no SIN_CAMBIOS).
        productor.send(new ProducerRecord<>(KafkaTopics.REPORTES_EVENTOS, 5, "3",
                eventoReporte(eventId, ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, 3, "EN_REVISION", "resuelto"))).get();

        List<ConsumerRecord<String, String>> recibidos = new ArrayList<>();
        await().atMost(ESPERA).untilAsserted(() -> {
            KafkaTestUtils.getRecords(dlt, Duration.ofMillis(500)).forEach(recibidos::add);
            assertThat(recibidos).anyMatch(r -> r.value().contains(eventId));
        });
        ConsumerRecord<String, String> registro = recibidos.stream()
                .filter(r -> r.value().contains(eventId)).findFirst().orElseThrow();
        assertThat(registro.partition()).isEqualTo(5);
        assertThat(header(registro, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("estadoNuevo");
        assertThat(eventoProcesadoRepository.existsById(eventId)).isFalse();
    }

    @Test
    void siLaTransaccionHaceRollbackNoSePublicaEnKafka() {
        Consumer<String, String> consumidor = consumidorDe(KafkaTopics.MANTENIMIENTOS_EVENTOS);

        MantenimientoRequest request = new MantenimientoRequest();
        request.setAreaVerdeId(2L);
        request.setFechaProgramada(LocalDate.of(2026, 12, 20));
        request.setResponsable("Cuadrilla Oriente");
        request.setReporteIds(List.of());
        // El evento se emite DENTRO de la transacción (publishEvent) y luego la transacción se revierte.
        transactionTemplate.executeWithoutResult(estado -> {
            mantenimientoService.programarMantenimiento(request);
            estado.setRollbackOnly();
        });

        assertThat(kafkaOutboxRepository.count()).isZero();
        List<ConsumerRecord<String, String>> recibidos = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            KafkaTestUtils.getRecords(consumidor, Duration.ofMillis(500)).forEach(recibidos::add);
        }
        assertThat(recibidos).noneMatch(r -> "2".equals(r.key()));
    }

    @Test
    void programarMantenimientoPublicaElEventoTrasElCommit() throws Exception {
        Consumer<String, String> consumidor = consumidorDe(KafkaTopics.MANTENIMIENTOS_EVENTOS);

        MantenimientoRequest request = new MantenimientoRequest();
        request.setAreaVerdeId(1L);
        request.setFechaProgramada(LocalDate.of(2026, 12, 15));
        request.setResponsable("Cuadrilla Centro");
        request.setReporteIds(List.of(11L, 12L));
        Mantenimiento m = mantenimientoService.programarMantenimiento(request);

        List<ConsumerRecord<String, String>> recibidos = new ArrayList<>();
        await().atMost(ESPERA).untilAsserted(() -> {
            KafkaTestUtils.getRecords(consumidor, Duration.ofMillis(500)).forEach(recibidos::add);
            assertThat(recibidos).isNotEmpty();
        });

        ConsumerRecord<String, String> registro = recibidos.get(0);
        assertThat(registro.key()).isEqualTo("1");
        assertThat(registro.headers().lastHeader("__TypeId__")).isNull();
        JsonNode json = objectMapper.readTree(registro.value());
        assertThat(json.get("tipo").asText()).isEqualTo(MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO);
        assertThat(json.get("mantenimientoId").asLong()).isEqualTo(m.getId());
        assertThat(json.get("areaVerdeId").asLong()).isEqualTo(1L);
        assertThat(json.get("areaNombre").asText()).isEqualTo("Plaza de Armas");
        assertThat(json.get("fechaProgramada").asText()).isEqualTo("2026-12-15");
        assertThat(json.get("occurredAt").isTextual()).isTrue();
        assertThat(Instant.parse(json.get("occurredAt").asText())).isNotNull();
        assertThat(json.get("origen").asText()).isEqualTo("ms-areas");
        assertThat(json.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(json.get("reporteIds")).hasSize(2);
        // Con el ack de Kafka el relay borra la fila del outbox.
        await().atMost(ESPERA).until(() -> kafkaOutboxRepository.count() == 0);
    }

    private static String header(ConsumerRecord<?, ?> registro, String nombre) {
        var h = registro.headers().lastHeader(nombre);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }
}
