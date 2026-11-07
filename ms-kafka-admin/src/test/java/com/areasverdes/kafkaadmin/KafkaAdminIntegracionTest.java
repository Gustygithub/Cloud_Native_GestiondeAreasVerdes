package com.areasverdes.kafkaadmin;

import com.areasverdes.kafkaadmin.dto.ConsumerGroupDetalleResponse;
import com.areasverdes.kafkaadmin.dto.EstrategiaReset;
import com.areasverdes.kafkaadmin.dto.ResetOffsetsRequest;
import com.areasverdes.kafkaadmin.dto.TopicDetalleResponse;
import com.areasverdes.kafkaadmin.dto.TopicRequest;
import com.areasverdes.kafkaadmin.exception.ConflictoKafkaException;
import com.areasverdes.kafkaadmin.exception.RecursoNoEncontradoException;
import com.areasverdes.kafkaadmin.service.KafkaAdminService;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.test.EmbeddedKafkaBroker;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.kafka.test.utils.KafkaTestUtils;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * De punta a punta contra un broker Kafka EMBEBIDO (sin Docker): HTTP → controller → KafkaAdminService
 * → AdminClient real. Crea, describe, altera y borra tópicos, y mide/reposiciona el lag de un grupo.
 */
@SpringBootTest(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "spring.kafka.consumer.auto-offset-reset=earliest",
        "security.jwt.issuer-uri=http://issuer.test",
        "kafka-admin.request-timeout-ms=5000",
        "kafka-admin.api-timeout-ms=10000",
        "app.kafka.topicos.replicas=1",
        "app.kafka.topicos.min-isr=1"})
@AutoConfigureMockMvc
@EmbeddedKafka(count = 1, partitions = 1)
class KafkaAdminIntegracionTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private KafkaAdminService servicio;
    @Autowired private KafkaTemplate<String, String> kafkaTemplate;
    @Autowired private EmbeddedKafkaBroker broker;

    @MockBean private JwtDecoder jwtDecoder;

    private final RequestPostProcessor admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))
            .jwt(j -> j.claim("preferred_username", "admin@areasverdes.cl"));

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String cuerpo) {
        return request.contentType(MediaType.APPLICATION_JSON).content(cuerpo);
    }

    /** Los metadatos del clúster se propagan de forma asíncrona: se reintenta hasta 15 s. */
    private static void esperarHasta(String descripcion, BooleanSupplier condicion) throws InterruptedException {
        long limite = System.currentTimeMillis() + 15_000;
        while (System.currentTimeMillis() < limite) {
            try {
                if (condicion.getAsBoolean()) {
                    return;
                }
            } catch (RuntimeException e) {
                // todavía no visible: se reintenta
            }
            Thread.sleep(200);
        }
        fail("No se cumplió a tiempo: " + descripcion);
    }

    private String configDe(String topico, String clave) {
        TopicDetalleResponse detalle = servicio.obtenerTopico(topico);
        return detalle.configs().stream().filter(c -> c.nombre().equals(clave)).findFirst()
                .map(c -> c.valor()).orElse(null);
    }

    // ---------------------------------------------------------------- clúster

    @Test
    void describeElClusterEmbebido() throws Exception {
        mockMvc.perform(get("/api/kafka/cluster").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.clusterId").isNotEmpty())
                .andExpect(jsonPath("$.cantidadBrokers").value(1))
                .andExpect(jsonPath("$.brokers[0].host").isNotEmpty())
                .andExpect(jsonPath("$.brokers[0].port").isNumber());
    }

    // ---------------------------------------------------------------- tópicos

    @Test
    void cicloDeVidaCompletoDeUnTopico() throws Exception {
        String cuerpo = "{\"nombre\":\"it.ciclo\",\"particiones\":3,\"factorReplicacion\":1,"
                + "\"configs\":{\"retention.ms\":\"3600000\",\"cleanup.policy\":\"delete\"}}";

        mockMvc.perform(json(post("/api/kafka/topics"), cuerpo).with(admin))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "http://localhost/api/kafka/topics/it.ciclo"))
                .andExpect(jsonPath("$.particiones").value(3))
                .andExpect(jsonPath("$.configs['retention.ms']").value("3600000"));

        // Crear de nuevo el mismo tópico → 409 (TopicExistsException).
        mockMvc.perform(json(post("/api/kafka/topics"), cuerpo).with(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("ya existe")));

        esperarHasta("el tópico es visible", () -> servicio.obtenerTopico("it.ciclo").particiones() == 3);
        mockMvc.perform(get("/api/kafka/topics/it.ciclo").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.factorReplicacion").value(1))
                .andExpect(jsonPath("$.detalleParticiones.length()").value(3))
                .andExpect(jsonPath("$.detalleParticiones[0].lider").isNumber())
                .andExpect(jsonPath("$.detalleParticiones[0].isr[0]").isNumber())
                .andExpect(jsonPath("$.detalleParticiones[0].offsetFin").value(0))
                .andExpect(jsonPath("$.configs[?(@.nombre=='retention.ms')].valor").value(hasItem("3600000")))
                .andExpect(jsonPath("$.configs[?(@.nombre=='min.insync.replicas')]").isNotEmpty());

        mockMvc.perform(get("/api/kafka/topics").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].nombre").value(hasItem("it.ciclo")));

        // PATCH: SET retention.ms y compact,delete.
        mockMvc.perform(json(patch("/api/kafka/topics/it.ciclo/configs"),
                        "{\"retention.ms\":\"7200000\",\"cleanup.policy\":\"delete,compact\"}").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.aplicadas['cleanup.policy']").value("compact,delete"));
        esperarHasta("retention.ms = 7200000", () -> "7200000".equals(configDe("it.ciclo", "retention.ms")));

        // PATCH con null → DELETE: retention.ms vuelve al default del broker (7 días).
        mockMvc.perform(json(patch("/api/kafka/topics/it.ciclo/configs"), "{\"retention.ms\":null}").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.restablecidas[0]").value("retention.ms"));
        esperarHasta("retention.ms vuelve al default", () -> "604800000".equals(configDe("it.ciclo", "retention.ms")));

        // Valores y claves inválidas → 400 sin tocar el broker.
        mockMvc.perform(json(patch("/api/kafka/topics/it.ciclo/configs"), "{\"cleanup.policy\":\"borrar\"}").with(admin))
                .andExpect(status().isBadRequest());
        mockMvc.perform(json(patch("/api/kafka/topics/it.ciclo/configs"), "{\"retention.ms\":\"-5\"}").with(admin))
                .andExpect(status().isBadRequest());
        mockMvc.perform(json(patch("/api/kafka/topics/it.ciclo/configs"), "{\"unclean.leader.election.enable\":\"true\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("no permitida")));
        mockMvc.perform(json(patch("/api/kafka/topics/it.ciclo/configs"), "{\"min.insync.replicas\":\"2\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("factor de replicación")));

        // Particiones: no se pueden reducir ni igualar; sí ampliar.
        mockMvc.perform(json(post("/api/kafka/topics/it.ciclo/particiones"), "{\"total\":2}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("mayor que las particiones actuales")));
        mockMvc.perform(json(post("/api/kafka/topics/it.ciclo/particiones"), "{\"total\":5}").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.particionesAnteriores").value(3))
                .andExpect(jsonPath("$.particionesActuales").value(5));
        esperarHasta("el tópico tiene 5 particiones", () -> servicio.obtenerTopico("it.ciclo").particiones() == 5);

        // Borrar → 204 y luego 404.
        mockMvc.perform(delete("/api/kafka/topics/it.ciclo").with(admin)).andExpect(status().isNoContent());
        esperarHasta("el tópico ya no existe", () -> {
            try {
                servicio.obtenerTopico("it.ciclo");
                return false;
            } catch (RecursoNoEncontradoException e) {
                return true;
            }
        });
        mockMvc.perform(get("/api/kafka/topics/it.ciclo").with(admin)).andExpect(status().isNotFound());
        mockMvc.perform(delete("/api/kafka/topics/it.ciclo").with(admin)).andExpect(status().isNotFound());
    }

    @Test
    void factorDeReplicacionMayorQueLosBrokersDevuelve400() throws Exception {
        mockMvc.perform(json(post("/api/kafka/topics"), "{\"nombre\":\"it.rf\",\"particiones\":1,\"factorReplicacion\":3}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("supera la cantidad de brokers del clúster (1)")));
    }

    @Test
    void topicoInexistenteDevuelve404() throws Exception {
        mockMvc.perform(get("/api/kafka/topics/no.existe").with(admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("El tópico 'no.existe' no existe"));
        mockMvc.perform(json(patch("/api/kafka/topics/no.existe/configs"), "{\"retention.ms\":\"1000\"}").with(admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void losTopicosInternosYLosDeLaPlataformaEstanProtegidos() throws Exception {
        mockMvc.perform(delete("/api/kafka/topics/__consumer_offsets").with(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("tópico interno")));
        mockMvc.perform(json(patch("/api/kafka/topics/__consumer_offsets/configs"), "{\"retention.ms\":\"1000\"}").with(admin))
                .andExpect(status().isConflict());
        mockMvc.perform(json(post("/api/kafka/topics"), "{\"nombre\":\"__mio\",\"particiones\":1,\"factorReplicacion\":1}").with(admin))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/kafka/topics/areasverdes.reportes.eventos").with(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("plataforma de streaming")));
    }

    // -------------------------------------------------------- consumer groups

    @Test
    void lagYResetDeOffsetsDeUnGrupo() throws Exception {
        servicio.crearTopico(new TopicRequest("it.lag", 2, 1, Map.of()));
        esperarHasta("el tópico it.lag es visible", () -> servicio.obtenerTopico("it.lag").particiones() == 2);
        Instant antesDeProducir = Instant.now().minusSeconds(1);
        for (int i = 0; i < 10; i++) {
            kafkaTemplate.send("it.lag", "area-" + (i % 3), "evento-" + i).get();
        }

        mockMvc.perform(get("/api/kafka/topics/it.lag").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mensajesTotales").value(10));

        // Grupo que no existe (DEAD sin offsets): sin crearSiNoExiste → 404, no se crea un grupo fantasma.
        mockMvc.perform(json(post("/api/kafka/consumer-groups/it-grupo/reset-offsets"),
                        "{\"topico\":\"it.lag\",\"estrategia\":\"earliest\"}").with(admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message", containsString("crearSiNoExiste")));
        mockMvc.perform(get("/api/kafka/consumer-groups/it-grupo").with(admin)).andExpect(status().isNotFound());

        // Con crearSiNoExiste=true el grupo nuevo se posiciona al inicio → lag 10.
        mockMvc.perform(json(post("/api/kafka/consumer-groups/it-grupo/reset-offsets"),
                        "{\"topico\":\"it.lag\",\"estrategia\":\"earliest\",\"crearSiNoExiste\":true}").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.particiones.length()").value(2))
                .andExpect(jsonPath("$.particiones[0].offsetNuevo").value(0));
        mockMvc.perform(get("/api/kafka/consumer-groups/it-grupo").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.estado").value("EMPTY"))
                .andExpect(jsonPath("$.lagTotal").value(10))
                .andExpect(jsonPath("$.offsets.length()").value(2));
        mockMvc.perform(get("/api/kafka/consumer-groups").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.groupId=='it-grupo')].lagTotal").value(hasItem(10)));

        // LATEST → lag 0.
        servicio.resetearOffsets("it-grupo", new ResetOffsetsRequest("it.lag", EstrategiaReset.LATEST, null, null));
        assertThat(servicio.obtenerConsumerGroup("it-grupo").lagTotal()).isZero();

        // OFFSET 2 en ambas particiones (acotado al rango de cada una).
        ConsumerGroupDetalleResponse conOffset2;
        servicio.resetearOffsets("it-grupo", new ResetOffsetsRequest("it.lag", EstrategiaReset.OFFSET, "2", null));
        conOffset2 = servicio.obtenerConsumerGroup("it-grupo");
        assertThat(conOffset2.offsets()).allSatisfy(o -> assertThat(o.offsetComprometido()).isLessThanOrEqualTo(2));
        assertThat(conOffset2.lagTotal()).isEqualTo(10 - conOffset2.offsets().stream().mapToLong(o -> o.offsetComprometido()).sum());

        // TIMESTAMP anterior a todo → lag 10; TIMESTAMP futuro → al final, lag 0.
        servicio.resetearOffsets("it-grupo", new ResetOffsetsRequest("it.lag", EstrategiaReset.TIMESTAMP, antesDeProducir.toString(), null));
        assertThat(servicio.obtenerConsumerGroup("it-grupo").lagTotal()).isEqualTo(10);
        servicio.resetearOffsets("it-grupo", new ResetOffsetsRequest("it.lag", EstrategiaReset.TIMESTAMP,
                Long.toString(Instant.now().plusSeconds(3600).toEpochMilli()), null));
        assertThat(servicio.obtenerConsumerGroup("it-grupo").lagTotal()).isZero();

        // Valor ausente o inválido → 400.
        mockMvc.perform(json(post("/api/kafka/consumer-groups/it-grupo/reset-offsets"),
                        "{\"topico\":\"it.lag\",\"estrategia\":\"OFFSET\"}").with(admin))
                .andExpect(status().isBadRequest());
        mockMvc.perform(json(post("/api/kafka/consumer-groups/it-grupo/reset-offsets"),
                        "{\"topico\":\"it.lag\",\"estrategia\":\"TIMESTAMP\",\"valor\":\"ayer\"}").with(admin))
                .andExpect(status().isBadRequest());
        // Tópico inexistente → 404.
        mockMvc.perform(json(post("/api/kafka/consumer-groups/it-grupo/reset-offsets"),
                        "{\"topico\":\"no.existe\",\"estrategia\":\"EARLIEST\"}").with(admin))
                .andExpect(status().isNotFound());

        // Eliminar el grupo vacío → 204 y luego 404.
        mockMvc.perform(delete("/api/kafka/consumer-groups/it-grupo").with(admin)).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/kafka/consumer-groups/it-grupo").with(admin)).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/kafka/consumer-groups").with(admin))
                .andExpect(jsonPath("$[*].groupId").value(not(hasItem("it-grupo"))));
    }

    @Test
    void conUnConsumidorActivoNoSePuedeResetearNiEliminarElGrupo() throws Exception {
        servicio.crearTopico(new TopicRequest("it.activo", 1, 1, Map.of()));
        esperarHasta("el tópico it.activo es visible", () -> servicio.obtenerTopico("it.activo").particiones() == 1);
        kafkaTemplate.send("it.activo", "area-1", "evento").get();

        Map<String, Object> props = KafkaTestUtils.consumerProps("it-activo", "false", broker);
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (KafkaConsumer<String, String> consumidor = new KafkaConsumer<>(props)) {
            consumidor.subscribe(List.of("it.activo"));
            long limite = System.currentTimeMillis() + 15_000;
            int leidos = 0;
            while (leidos == 0 && System.currentTimeMillis() < limite) {
                leidos += consumidor.poll(Duration.ofMillis(500)).count();
            }
            assertThat(leidos).isEqualTo(1);
            consumidor.commitSync();

            ConsumerGroupDetalleResponse detalle = servicio.obtenerConsumerGroup("it-activo");
            assertThat(detalle.estado()).isEqualTo("STABLE");
            assertThat(detalle.miembros()).hasSize(1);
            assertThat(detalle.miembros().get(0).asignaciones()).extracting(a -> a.topico()).containsExactly("it.activo");
            assertThat(detalle.lagTotal()).isZero();

            mockMvc.perform(json(post("/api/kafka/consumer-groups/it-activo/reset-offsets"),
                            "{\"topico\":\"it.activo\",\"estrategia\":\"EARLIEST\"}").with(admin))
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.message", containsString("STABLE")));
            mockMvc.perform(delete("/api/kafka/consumer-groups/it-activo").with(admin))
                    .andExpect(status().isConflict());
        }

        // El consumidor salió del grupo (LeaveGroup al cerrar): queda EMPTY y ya se puede eliminar.
        esperarHasta("el grupo queda vacío", () -> "EMPTY".equals(servicio.obtenerConsumerGroup("it-activo").estado()));
        servicio.eliminarConsumerGroup("it-activo");
        assertThatThrownBy(() -> servicio.obtenerConsumerGroup("it-activo")).isInstanceOf(RecursoNoEncontradoException.class);
        assertThatThrownBy(() -> servicio.eliminarConsumerGroup("it-activo"))
                .isInstanceOfAny(RecursoNoEncontradoException.class, ConflictoKafkaException.class);
    }

    @Test
    void grupoInexistenteDevuelve404() throws Exception {
        mockMvc.perform(get("/api/kafka/consumer-groups/grupo-fantasma").with(admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("El consumer group 'grupo-fantasma' no existe"));
        mockMvc.perform(delete("/api/kafka/consumer-groups/grupo-fantasma").with(admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void elListadoOcultaLosInternosSalvoQueSePidan() throws Exception {
        // __consumer_offsets existe en cuanto algún grupo compromete offsets.
        servicio.crearTopico(new TopicRequest("it.internos", 1, 1, Map.of()));
        esperarHasta("el tópico it.internos es visible", () -> servicio.obtenerTopico("it.internos").particiones() == 1);
        servicio.resetearOffsets("it-internos", new ResetOffsetsRequest("it.internos", EstrategiaReset.EARLIEST, null, true));

        mockMvc.perform(get("/api/kafka/topics").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].nombre").value(not(hasItem("__consumer_offsets"))));
        mockMvc.perform(get("/api/kafka/topics").param("incluirInternos", "true").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.nombre=='__consumer_offsets')].interno").value(hasItem(true)))
                .andExpect(jsonPath("$[?(@.nombre=='__consumer_offsets')].protegido").value(hasItem(true)));
    }
}
