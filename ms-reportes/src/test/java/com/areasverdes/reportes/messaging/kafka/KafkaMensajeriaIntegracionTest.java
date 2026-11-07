package com.areasverdes.reportes.messaging.kafka;

import com.areasverdes.reportes.auditoria.AuditoriaMantenimiento;
import com.areasverdes.reportes.auditoria.AuditoriaMantenimientoRepository;
import com.areasverdes.reportes.client.AreaVerdeDto;
import com.areasverdes.reportes.client.AreasRpcClient;
import com.areasverdes.reportes.dto.ReporteRequest;
import com.areasverdes.reportes.entity.CategoriaReporte;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.service.ReporteService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;

/**
 * Integración con un broker Kafka EMBEBIDO (sin Docker): tópicos creados por los NewTopic de
 * KafkaConfig con 1 réplica, consumidor de auditoría, DLT y productor de reportes.eventos.
 * Los mensajes de entrada se publican como JSON plano (String), igual que el contrato entre servicios.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:reportes_kafka_it;DB_CLOSE_DELAY=-1",
        "app.kafka.habilitado=true",
        "app.kafka.topicos.replicas=1",
        "app.kafka.topicos.min-isr=1",
        "app.kafka.reintentos.intervalo-inicial-ms=100"
})
@EmbeddedKafka(count = 1, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@DirtiesContext
class KafkaMensajeriaIntegracionTest {

    private static final Duration ESPERA = Duration.ofSeconds(30);

    @MockBean private RabbitTemplate rabbitTemplate;
    @MockBean private JwtDecoder jwtDecoder;
    @MockBean private AreasRpcClient areasRpcClient;

    @Autowired private EmbeddedKafkaBroker broker;
    @Autowired private AuditoriaMantenimientoRepository auditoriaRepository;
    @Autowired private ReporteService reporteService;

    private final ObjectMapper mapper = new ObjectMapper();
    private KafkaTemplate<String, String> productorJson;
    private DefaultKafkaProducerFactory<String, String> productorFactory;

    @BeforeEach
    void setUp() {
        Map<String, Object> props = KafkaTestUtils.producerProps(broker);
        productorFactory = new DefaultKafkaProducerFactory<>(props, new StringSerializer(), new StringSerializer());
        productorJson = new KafkaTemplate<>(productorFactory);
        when(areasRpcClient.obtenerArea(1L)).thenReturn(new AreaVerdeDto(1L, "Plaza de Armas", "Centro", "PLAZA", "ACTIVA"));
    }

    @AfterEach
    void tearDown() {
        productorFactory.destroy();
    }

    private static String mantenimientoJson(String eventId, String mantenimientoId) {
        return """
                {"eventId":"%s","tipo":"MANTENIMIENTO_PROGRAMADO","occurredAt":"2026-11-07T10:15:30Z",
                 "schemaVersion":1,"origen":"ms-areas","mantenimientoId":%s,"areaVerdeId":3,
                 "areaNombre":"Parque Bicentenario","fechaProgramada":"2026-11-10","responsable":"Cuadrilla A",
                 "reporteIds":[1,2],"campoNuevoDesconocido":"se ignora"}
                """.formatted(eventId, mantenimientoId);
    }

    private Consumer<String, String> consumidor(String grupo, String topico) {
        Map<String, Object> props = KafkaTestUtils.consumerProps(grupo, "false", broker);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        Consumer<String, String> consumer = new DefaultKafkaConsumerFactory<>(props,
                new StringDeserializer(), new StringDeserializer()).createConsumer();
        consumer.subscribe(List.of(topico));
        return consumer;
    }

    @Test
    void eventoDeMantenimientoValidoSePersisteEnAuditoriaUnaSolaVez() throws Exception {
        String eventId = UUID.randomUUID().toString();
        String json = mantenimientoJson(eventId, "77");

        productorJson.send(KafkaTopics.MANTENIMIENTOS_EVENTOS, "3", json).get();
        // Reentrega del mismo evento (at-least-once): no debe duplicar el registro.
        productorJson.send(KafkaTopics.MANTENIMIENTOS_EVENTOS, "3", json).get();

        await().atMost(ESPERA).until(() -> auditoriaRepository.existsByEventId(eventId));
        Thread.sleep(1500); // margen para que el duplicado también se procese
        List<AuditoriaMantenimiento> registros = auditoriaRepository.findAll().stream()
                .filter(a -> a.getEventId().equals(eventId)).toList();
        assertThat(registros).singleElement().satisfies(a -> {
            assertThat(a.getTipo()).isEqualTo("MANTENIMIENTO_PROGRAMADO");
            assertThat(a.getMantenimientoId()).isEqualTo(77L);
            assertThat(a.getAreaVerdeId()).isEqualTo(3L);
            assertThat(a.getReporteIds()).isEqualTo("1,2");
            assertThat(a.getOccurredAt()).hasToString("2026-11-07T10:15:30Z");
            assertThat(a.getRecibidoEn()).isNotNull();
        });
    }

    @Test
    void eventosInvalidosOIlegiblesVanAlDltConservandoLaParticion() throws Exception {
        String eventIdInvalido = UUID.randomUUID().toString();
        // Sin mantenimientoId → falla la validación (no reintentable).
        productorJson.send(new ProducerRecord<>(KafkaTopics.MANTENIMIENTOS_EVENTOS, 1, "3",
                mantenimientoJson(eventIdInvalido, "null"))).get();
        // No es JSON → falla la deserialización (ErrorHandlingDeserializer).
        productorJson.send(new ProducerRecord<>(KafkaTopics.MANTENIMIENTOS_EVENTOS, 2, "3", "esto-no-es-json{")).get();

        List<ConsumerRecord<String, String>> recibidos = new ArrayList<>();
        try (Consumer<String, String> consumer = consumidor("test-dlt-" + UUID.randomUUID(),
                KafkaTopics.MANTENIMIENTOS_EVENTOS_DLT)) {
            await().atMost(ESPERA).until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(recibidos::add);
                return buscar(recibidos, eventIdInvalido).isPresent() && buscar(recibidos, "esto-no-es-json{").isPresent();
            });
        }

        ConsumerRecord<String, String> invalido = buscar(recibidos, eventIdInvalido).orElseThrow();
        assertThat(invalido.partition()).isEqualTo(1);
        assertThat(header(invalido, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(KafkaTopics.MANTENIMIENTOS_EVENTOS);
        assertThat(header(invalido, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("mantenimientoId");

        ConsumerRecord<String, String> ilegible = buscar(recibidos, "esto-no-es-json{").orElseThrow();
        assertThat(ilegible.partition()).isEqualTo(2);
        assertThat(ilegible.value()).isEqualTo("esto-no-es-json{"); // bytes originales intactos
        assertThat(header(ilegible, KafkaHeaders.DLT_EXCEPTION_FQCN)).contains("DeserializationException");

        assertThat(auditoriaRepository.existsByEventId(eventIdInvalido)).isFalse();
    }

    @Test
    void eventosFueraDeContratoVanAlDltSinAuditarse() throws Exception {
        String eventIdTipo = UUID.randomUUID().toString();
        String eventIdVersion = UUID.randomUUID().toString();
        // tipo fuera de la enumeración del contrato.
        productorJson.send(new ProducerRecord<>(KafkaTopics.MANTENIMIENTOS_EVENTOS, 0, "3",
                mantenimientoJson(eventIdTipo, "78").replace("MANTENIMIENTO_PROGRAMADO", "MANTENIMIENTO_CANCELADO"))).get();
        // schemaVersion no soportada.
        productorJson.send(new ProducerRecord<>(KafkaTopics.MANTENIMIENTOS_EVENTOS, 0, "3",
                mantenimientoJson(eventIdVersion, "79").replace("\"schemaVersion\":1", "\"schemaVersion\":2"))).get();

        List<ConsumerRecord<String, String>> recibidos = new ArrayList<>();
        try (Consumer<String, String> consumer = consumidor("test-dlt-contrato-" + UUID.randomUUID(),
                KafkaTopics.MANTENIMIENTOS_EVENTOS_DLT)) {
            await().atMost(ESPERA).until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(recibidos::add);
                return buscar(recibidos, eventIdTipo).isPresent() && buscar(recibidos, eventIdVersion).isPresent();
            });
        }

        assertThat(header(buscar(recibidos, eventIdTipo).orElseThrow(), KafkaHeaders.DLT_EXCEPTION_MESSAGE))
                .contains("tipo");
        assertThat(header(buscar(recibidos, eventIdVersion).orElseThrow(), KafkaHeaders.DLT_EXCEPTION_MESSAGE))
                .contains("schemaVersion");
        assertThat(auditoriaRepository.existsByEventId(eventIdTipo)).isFalse();
        assertThat(auditoriaRepository.existsByEventId(eventIdVersion)).isFalse();
    }

    @Test
    void eventosDelSimuladorSeIgnoranSinAuditarSinDltYConOffsetConfirmado() throws Exception {
        String eventIdSimulado = UUID.randomUUID().toString();
        String eventIdReal = UUID.randomUUID().toString();
        String simulado = mantenimientoJson(eventIdSimulado, "901")
                .replace("\"origen\":\"ms-areas\"", "\"origen\":\"simulador\"")
                .replace("\"areaVerdeId\":3", "\"areaVerdeId\":9003");
        // Misma partición: cuando el evento real queda auditado, el simulado ya se procesó antes.
        var meta = productorJson.send(new ProducerRecord<>(KafkaTopics.MANTENIMIENTOS_EVENTOS, 0, "9003", simulado))
                .get().getRecordMetadata();
        var metaReal = productorJson.send(new ProducerRecord<>(KafkaTopics.MANTENIMIENTOS_EVENTOS, 0, "3",
                mantenimientoJson(eventIdReal, "902"))).get().getRecordMetadata();
        assertThat(metaReal.offset()).isGreaterThan(meta.offset());

        await().atMost(ESPERA).until(() -> auditoriaRepository.existsByEventId(eventIdReal));
        assertThat(auditoriaRepository.existsByEventId(eventIdSimulado)).isFalse();

        // Offset confirmado por el grupo de auditoría más allá del evento simulado.
        TopicPartition tp = new TopicPartition(KafkaTopics.MANTENIMIENTOS_EVENTOS, 0);
        try (AdminClient admin = AdminClient.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, broker.getBrokersAsString()))) {
            await().atMost(ESPERA).until(() -> {
                OffsetAndMetadata confirmado = admin.listConsumerGroupOffsets(KafkaTopics.GRUPO_AUDITORIA)
                        .partitionsToOffsetAndMetadata().get().get(tp);
                return confirmado != null && confirmado.offset() > meta.offset();
            });
        }

        // Nada del simulador llegó al DLT.
        List<ConsumerRecord<String, String>> enDlt = new ArrayList<>();
        try (Consumer<String, String> consumer = consumidor("test-dlt-simulador-" + UUID.randomUUID(),
                KafkaTopics.MANTENIMIENTOS_EVENTOS_DLT)) {
            long hasta = System.currentTimeMillis() + 3000;
            while (System.currentTimeMillis() < hasta) {
                consumer.poll(Duration.ofMillis(500)).forEach(enDlt::add);
            }
        }
        assertThat(buscar(enDlt, eventIdSimulado)).isEmpty();
    }

    @Test
    void elLoteDeMantenimientoPublicaSoloLosCambiosDeEstadoEnReportesEventos() throws Exception {
        Reporte a = reporteService.crearReporte(request(), "ana@example.com", "Ana");
        Reporte b = reporteService.crearReporte(request(), "ana@example.com", "Ana");
        reporteService.actualizarEstado(b.getId(), EstadoReporte.EN_MANTENIMIENTO);

        reporteService.cambiarEstadoLote(List.of(a.getId(), b.getId()), EstadoReporte.EN_MANTENIMIENTO, 5L);

        List<ConsumerRecord<String, String>> recibidos = new ArrayList<>();
        try (Consumer<String, String> consumer = consumidor("test-lote-" + UUID.randomUUID(),
                KafkaTopics.REPORTES_EVENTOS)) {
            await().atMost(ESPERA).until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(recibidos::add);
                return delReporte(recibidos, a.getId()).size() >= 2 && delReporte(recibidos, b.getId()).size() >= 2;
            });
            Thread.sleep(1000); // margen por si llegara un evento de más
            consumer.poll(Duration.ofMillis(500)).forEach(recibidos::add);
        }

        // a: creado + cambio del lote. b: creado + cambio manual; el lote no repite su evento.
        assertThat(delReporte(recibidos, a.getId())).hasSize(2);
        assertThat(delReporte(recibidos, b.getId())).hasSize(2);
        JsonNode cambioA = mapper.readTree(delReporte(recibidos, a.getId()).get(1).value());
        assertThat(cambioA.get("estadoAnterior").asText()).isEqualTo("PENDIENTE");
        assertThat(cambioA.get("estadoNuevo").asText()).isEqualTo("EN_MANTENIMIENTO");
    }

    @Test
    void crearYCambiarEstadoDeUnReportePublicaEventosEnReportesEventos() throws Exception {
        Reporte creado = reporteService.crearReporte(request(), "ana@example.com", "Ana");
        reporteService.actualizarEstado(creado.getId(), EstadoReporte.EN_REVISION);

        List<ConsumerRecord<String, String>> recibidos = new ArrayList<>();
        try (Consumer<String, String> consumer = consumidor("test-reportes-" + UUID.randomUUID(),
                KafkaTopics.REPORTES_EVENTOS)) {
            await().atMost(ESPERA).until(() -> {
                consumer.poll(Duration.ofMillis(500)).forEach(recibidos::add);
                return delReporte(recibidos, creado.getId()).size() >= 2;
            });
        }

        List<ConsumerRecord<String, String>> delReporte = delReporte(recibidos, creado.getId());
        assertThat(delReporte).allSatisfy(r -> {
            assertThat(r.key()).isEqualTo("1"); // key = areaVerdeId
            assertThat(r.headers().lastHeader("__TypeId__")).isNull(); // sin headers de tipo
        });
        // Misma key → misma partición → orden garantizado.
        assertThat(delReporte).extracting(ConsumerRecord::partition).containsOnly(delReporte.get(0).partition());

        JsonNode creadoJson = mapper.readTree(delReporte.get(0).value());
        assertThat(creadoJson.get("tipo").asText()).isEqualTo("REPORTE_CREADO");
        assertThat(creadoJson.get("origen").asText()).isEqualTo("ms-reportes");
        assertThat(creadoJson.get("schemaVersion").asInt()).isEqualTo(1);
        assertThat(creadoJson.get("categoria").asText()).isEqualTo("PODA");
        assertThat(creadoJson.get("estadoNuevo").asText()).isEqualTo("PENDIENTE");
        assertThat(creadoJson.get("occurredAt").isTextual()).isTrue(); // Instant como ISO-8601
        assertThat(UUID.fromString(creadoJson.get("eventId").asText())).isNotNull();

        JsonNode cambioJson = mapper.readTree(delReporte.get(1).value());
        assertThat(cambioJson.get("tipo").asText()).isEqualTo("REPORTE_ESTADO_CAMBIADO");
        assertThat(cambioJson.get("estadoAnterior").asText()).isEqualTo("PENDIENTE");
        assertThat(cambioJson.get("estadoNuevo").asText()).isEqualTo("EN_REVISION");
    }

    private static ReporteRequest request() {
        ReporteRequest r = new ReporteRequest();
        r.setAreaVerdeId(1L);
        r.setDescripcion("Rama caída sobre el sendero");
        r.setCategoria(CategoriaReporte.PODA);
        return r;
    }

    private List<ConsumerRecord<String, String>> delReporte(List<ConsumerRecord<String, String>> registros, Long reporteId) {
        return registros.stream().filter(r -> {
            try {
                return mapper.readTree(r.value()).path("reporteId").asLong() == reporteId;
            } catch (Exception e) {
                return false;
            }
        }).toList();
    }

    private static Optional<ConsumerRecord<String, String>> buscar(List<ConsumerRecord<String, String>> registros, String texto) {
        return registros.stream().filter(r -> r.value() != null && r.value().contains(texto)).findFirst();
    }

    private static String header(ConsumerRecord<String, String> registro, String nombre) {
        var h = registro.headers().lastHeader(nombre);
        return h == null ? null : new String(h.value(), StandardCharsets.UTF_8);
    }
}
