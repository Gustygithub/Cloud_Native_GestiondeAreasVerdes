package com.areasverdes.metricas.messaging.kafka;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.dto.MantenimientoKafkaEvent;
import com.areasverdes.metricas.dto.MensajeDlt;
import com.areasverdes.metricas.dto.MetricasAreaResponse;
import com.areasverdes.metricas.dto.ReporteKafkaEvent;
import com.areasverdes.metricas.service.MetricasService;
import com.areasverdes.metricas.simulador.SimuladorEventosService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;
import static org.awaitility.Awaitility.await;

/**
 * Integración de punta a punta con un broker Kafka embebido (KRaft, sin Docker): los eventos publicados
 * llegan a los listeners del grupo metricas-tiempo-real y se reflejan en las métricas; los duplicados se
 * descartan; los mensajes inválidos (JSON roto o sin campos obligatorios) terminan en el DLT sin reintentos;
 * y los snapshots por área se publican en el tópico compactado.
 */
@SpringBootTest(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "app.kafka.topicos.replicas=1",
        "app.kafka.topicos.min-isr=1",
        "app.kafka.snapshot.intervalo-ms=300",
        "security.jwt.issuer-uri=http://localhost/issuer-de-prueba"
})
@EmbeddedKafka(kraft = true, count = 1)
class KafkaMetricasIntegrationTest {

    private static final Duration ESPERA = Duration.ofSeconds(30);

    @Autowired private KafkaTemplate<String, Object> kafkaTemplate;
    @Autowired private MetricasService metricasService;
    @Autowired private SimuladorEventosService simulador;
    @Autowired private EmbeddedKafkaBroker broker;
    @Autowired private ObjectMapper objectMapper;
    @MockBean private JwtDecoder jwtDecoder;

    private final List<Consumer<String, String>> consumidores = new ArrayList<>();

    @AfterEach
    void cerrarConsumidores() {
        consumidores.forEach(Consumer::close);
        consumidores.clear();
    }

    private Consumer<String, String> consumidor(String topico) {
        Map<String, Object> props = KafkaTestUtils.consumerProps("test-" + UUID.randomUUID(), "false", broker);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        Consumer<String, String> consumidor = new DefaultKafkaConsumerFactory<>(props,
                new StringDeserializer(), new StringDeserializer()).createConsumer();
        consumidor.subscribe(List.of(topico));
        consumidores.add(consumidor);
        return consumidor;
    }

    private static ReporteKafkaEvent reporte(String tipo, long reporteId, long areaId, String anterior, String nuevo, Instant cuando) {
        return new ReporteKafkaEvent(UUID.randomUUID().toString(), tipo, cuando, 1, "ms-reportes", reporteId, areaId,
                "Parque de prueba " + areaId, "PODA", anterior, nuevo);
    }

    private MetricasAreaResponse area(long areaId) {
        return metricasService.metricasPorArea().stream()
                .filter(a -> a.areaVerdeId() == areaId)
                .findFirst().orElse(null);
    }

    @Test
    void losEventosPublicadosSeReflejanEnLasMetricasYLosDuplicadosSeDescartan() {
        long areaId = 101;
        Instant t0 = Instant.parse("2026-11-07T10:00:00Z");
        ReporteKafkaEvent creado = reporte(ReporteKafkaEvent.REPORTE_CREADO, 5001, areaId, null, "PENDIENTE", t0);
        String key = String.valueOf(areaId);

        kafkaTemplate.send(KafkaTopicos.REPORTES_EVENTOS, key, creado);
        kafkaTemplate.send(KafkaTopicos.REPORTES_EVENTOS, key, creado); // re-entrega: mismo eventId
        kafkaTemplate.send(KafkaTopicos.REPORTES_EVENTOS, key,
                reporte(ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, 5001, areaId, "PENDIENTE", "RESUELTO", t0.plusSeconds(90)));
        kafkaTemplate.send(KafkaTopicos.MANTENIMIENTOS_EVENTOS, key, new MantenimientoKafkaEvent(UUID.randomUUID().toString(),
                MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO, t0, 1, "ms-areas", 7001L, areaId, "Parque de prueba",
                LocalDate.of(2026, 11, 20), "Cuadrilla 2", List.of(5001L)));

        await().atMost(ESPERA).untilAsserted(() -> {
            MetricasAreaResponse metricas = area(areaId);
            assertThat(metricas).isNotNull();
            assertThat(metricas.reportesTotales()).isEqualTo(1);
            assertThat(metricas.reportesPorEstado()).containsOnly(entry("RESUELTO", 1L));
            assertThat(metricas.tiempoPromedioResolucionSegundos()).isEqualTo(90.0);
            assertThat(metricas.mantenimientosProgramados()).isEqualTo(1);
            assertThat(metricas.eventosProcesados()).isEqualTo(3);
        });
        assertThat(metricasService.metricasGlobales().eventosDuplicadosDescartados()).isGreaterThanOrEqualTo(1);
    }

    @Test
    void publicaElSnapshotDelAreaEnElTopicoCompactado() {
        long areaId = 202;
        Consumer<String, String> consumidor = consumidor(KafkaTopicos.METRICAS_AREA);
        kafkaTemplate.send(KafkaTopicos.REPORTES_EVENTOS, String.valueOf(areaId),
                reporte(ReporteKafkaEvent.REPORTE_CREADO, 6001, areaId, null, "PENDIENTE", Instant.now()));

        List<ConsumerRecord<String, String>> recibidos = new ArrayList<>();
        await().atMost(ESPERA).untilAsserted(() -> {
            KafkaTestUtils.getRecords(consumidor, Duration.ofMillis(500)).forEach(recibidos::add);
            assertThat(recibidos).anyMatch(r -> String.valueOf(areaId).equals(r.key()));
        });

        ConsumerRecord<String, String> snapshot = recibidos.stream()
                .filter(r -> String.valueOf(areaId).equals(r.key())).findFirst().orElseThrow();
        JsonNode json = leer(snapshot.value());
        assertThat(json.get("areaVerdeId").asLong()).isEqualTo(areaId);
        assertThat(json.get("reportesTotales").asLong()).isEqualTo(1);
        assertThat(json.get("reportesPorEstado").get("PENDIENTE").asLong()).isEqualTo(1);
        // Instant como ISO-8601 (string), no como número.
        assertThat(json.get("actualizadoEn").isTextual()).isTrue();
        // Sin headers de tipo: cada consumidor deserializa a su propio DTO.
        assertThat(snapshot.headers().lastHeader("__TypeId__")).isNull();
    }

    @Test
    void unJsonMalFormadoTerminaEnElDltConLaCausa() {
        Consumer<String, String> consumidorDlt = consumidor(KafkaTopicos.REPORTES_EVENTOS_DLT);
        long dltAntes = metricasService.metricasGlobales().eventosDlt();

        kafkaTemplate.send(KafkaTopicos.REPORTES_EVENTOS, "3", "{esto no es json".getBytes(StandardCharsets.UTF_8));

        ConsumerRecord<String, String> enDlt = esperarEnDlt(consumidorDlt, "{esto no es json");
        assertThat(enDlt.key()).isEqualTo("3");
        assertThat(header(enDlt, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(KafkaTopicos.REPORTES_EVENTOS);
        assertThat(header(enDlt, KafkaHeaders.DLT_EXCEPTION_FQCN)).contains("DeserializationException");

        // El listener del DLT (grupo metricas-dlt) lo registra con su causa.
        await().atMost(ESPERA).untilAsserted(() ->
                assertThat(metricasService.metricasGlobales().eventosDlt()).isGreaterThan(dltAntes));
        MensajeDlt registrado = metricasService.metricasGlobales().ultimosMensajesDlt().stream()
                .filter(m -> "{esto no es json".equals(m.valor())).findFirst().orElseThrow();
        assertThat(registrado.topicoOriginal()).isEqualTo(KafkaTopicos.REPORTES_EVENTOS);
        assertThat(registrado.causa()).isNotBlank();
        // El recoverer deja el grupo que rechazó el mensaje: el panel separa las copias de otros grupos.
        assertThat(registrado.grupoOriginal()).isEqualTo(KafkaTopicos.GRUPO_METRICAS);
    }

    @Test
    void elEndpointDelSimuladorPublicaUnEventoSinCamposObligatoriosQueVaAlDlt() {
        Consumer<String, String> consumidorDlt = consumidor(KafkaTopicos.REPORTES_EVENTOS_DLT);

        simulador.publicarInvalido("validacion");

        ConsumerRecord<String, String> enDlt = esperarEnDlt(consumidorDlt, "REPORTE_INVENTADO");
        assertThat(header(enDlt, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("Evento inválido");
        assertThat(header(enDlt, KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN)).contains("ConstraintViolationException");
    }

    private ConsumerRecord<String, String> esperarEnDlt(Consumer<String, String> consumidor, String contenido) {
        List<ConsumerRecord<String, String>> recibidos = new ArrayList<>();
        await().atMost(ESPERA).untilAsserted(() -> {
            KafkaTestUtils.getRecords(consumidor, Duration.ofMillis(500)).forEach(recibidos::add);
            assertThat(recibidos).anyMatch(r -> r.value() != null && r.value().contains(contenido));
        });
        return recibidos.stream().filter(r -> r.value() != null && r.value().contains(contenido)).findFirst().orElseThrow();
    }

    private static String header(ConsumerRecord<?, ?> registro, String nombre) {
        var header = registro.headers().lastHeader(nombre);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private JsonNode leer(String json) {
        try {
            return objectMapper.readTree(json);
        } catch (Exception ex) {
            throw new AssertionError("JSON inválido: " + json, ex);
        }
    }
}
