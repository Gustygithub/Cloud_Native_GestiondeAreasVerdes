package com.areasverdes.kafkaadmin;

import com.areasverdes.kafkaadmin.dto.TopicRequest;
import com.areasverdes.kafkaadmin.dto.VerificacionTopicoResponse;
import com.areasverdes.kafkaadmin.service.KafkaAdminService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.Map;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Reglas del contrato de tópicos contra un broker EMBEBIDO configurado como el clúster real en lo que
 * importa (min.insync.replicas=2 por defecto) pero con 1 réplica: protección de los tópicos de la
 * plataforma, DLT alineada con su origen, verificación del contrato y min.insync.replicas efectivo.
 */
@SpringBootTest(properties = {
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}",
        "security.jwt.issuer-uri=http://issuer.test",
        "kafka-admin.request-timeout-ms=5000",
        "kafka-admin.api-timeout-ms=10000",
        "app.kafka.topicos.replicas=1",
        "app.kafka.topicos.min-isr=1"})
@AutoConfigureMockMvc
@EmbeddedKafka(count = 1, partitions = 1, brokerProperties = {"min.insync.replicas=2"})
class ContratoPlataformaIntegracionTest {

    private static final String REPORTES = "areasverdes.reportes.eventos";
    private static final String REPORTES_DLT = "areasverdes.reportes.eventos.DLT";
    private static final String METRICAS = "areasverdes.metricas.area";
    private static final String MANTENIMIENTOS = "areasverdes.mantenimientos.eventos";

    @Autowired private MockMvc mockMvc;
    @Autowired private KafkaAdminService servicio;

    @MockBean private JwtDecoder jwtDecoder;

    private final RequestPostProcessor admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))
            .jwt(j -> j.claim("preferred_username", "admin@areasverdes.cl"));

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String cuerpo) {
        return request.contentType(MediaType.APPLICATION_JSON).content(cuerpo);
    }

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

    private void crear(String nombre, int particiones, Map<String, String> configs) throws InterruptedException {
        servicio.crearTopico(new TopicRequest(nombre, particiones, 1, configs));
        esperarHasta("el tópico " + nombre + " es visible", () -> servicio.obtenerTopico(nombre).particiones() == particiones);
    }

    @Test
    void elMinIsrPorDefectoDelBrokerSeValidaContraElFactorDeReplicacion() throws Exception {
        // Sin min.insync.replicas explícito heredaría el 2 del broker con RF 1: nadie podría escribir con acks=all.
        mockMvc.perform(json(post("/api/kafka/topics"), "{\"nombre\":\"it.rf1\",\"particiones\":1,\"factorReplicacion\":1}")
                        .with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("valor por defecto del broker (2)")));

        mockMvc.perform(json(post("/api/kafka/topics"), "{\"nombre\":\"it.rf1\",\"particiones\":1,\"factorReplicacion\":1,"
                        + "\"configs\":{\"min.insync.replicas\":\"1\"}}").with(admin))
                .andExpect(status().isCreated());
        esperarHasta("it.rf1 es visible", () -> servicio.obtenerTopico("it.rf1").particiones() == 1);

        // Restablecer min.insync.replicas (DELETE) lo dejaría en el 2 del broker → 400.
        mockMvc.perform(json(patch("/api/kafka/topics/it.rf1/configs"), "{\"min.insync.replicas\":null}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("valor por defecto del broker (2)")));
    }

    @Test
    void losTopicosDeLaPlataformaNoPierdenSuContratoYSeVerifican() throws Exception {
        crear(REPORTES, 6, Map.of("cleanup.policy", "delete", "retention.ms", "604800000", "min.insync.replicas", "1"));
        // DLT desalineada (4 ≠ 6) y tópico de snapshots con política equivocada: la verificación lo debe detectar.
        crear(REPORTES_DLT, 4, Map.of("cleanup.policy", "delete", "retention.ms", "1209600000", "min.insync.replicas", "1"));
        crear(METRICAS, 3, Map.of("cleanup.policy", "delete", "min.insync.replicas", "1"));

        // Particiones: no se amplían por la API (orden por areaVerdeId y DLT alineada).
        mockMvc.perform(json(post("/api/kafka/topics/" + REPORTES + "/particiones"), "{\"total\":8}").with(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("plataforma de streaming")));
        mockMvc.perform(json(post("/api/kafka/topics/" + REPORTES_DLT + "/particiones"), "{\"total\":6}").with(admin))
                .andExpect(status().isConflict());
        assertThat(servicio.obtenerTopico(REPORTES).particiones()).isEqualTo(6);

        // cleanup.policy y min.insync.replicas por debajo del contrato → 409.
        mockMvc.perform(json(patch("/api/kafka/topics/" + REPORTES + "/configs"), "{\"cleanup.policy\":\"compact\"}").with(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("cleanup.policy")));
        mockMvc.perform(json(patch("/api/kafka/topics/" + METRICAS + "/configs"), "{\"cleanup.policy\":null}").with(admin))
                .andExpect(status().isConflict());
        mockMvc.perform(json(patch("/api/kafka/topics/" + REPORTES + "/configs"), "{\"min.insync.replicas\":null}").with(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("min.insync.replicas")));

        // Ajustes no destructivos sí se permiten.
        mockMvc.perform(json(patch("/api/kafka/topics/" + REPORTES + "/configs"),
                        "{\"retention.ms\":\"604800000\",\"min.insync.replicas\":\"1\"}").with(admin))
                .andExpect(status().isOk());

        // Verificación del contrato.
        mockMvc.perform(get("/api/kafka/topics/plataforma/verificacion").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cumple").value(false))
                .andExpect(jsonPath("$.topicos.length()").value(5));

        Map<String, VerificacionTopicoResponse> porNombre = new java.util.HashMap<>();
        servicio.verificarPlataforma().topicos().forEach(t -> porNombre.put(t.nombre(), t));

        assertThat(porNombre.get(REPORTES).cumple()).as("diferencias: %s", porNombre.get(REPORTES).diferencias()).isTrue();
        assertThat(porNombre.get(REPORTES_DLT).diferencias()).extracting(d -> d.propiedad())
                .contains("particiones", "particiones (iguales al origen '" + REPORTES + "')");
        assertThat(porNombre.get(METRICAS).diferencias())
                .anySatisfy(d -> {
                    assertThat(d.propiedad()).isEqualTo("cleanup.policy");
                    assertThat(d.esperado()).isEqualTo("compact");
                    assertThat(d.actual()).isEqualTo("delete");
                })
                .anySatisfy(d -> assertThat(d.propiedad()).isEqualTo("segment.ms"));
        assertThat(porNombre.get(MANTENIMIENTOS).existe()).isFalse();
        assertThat(porNombre.get(MANTENIMIENTOS).cumple()).isFalse();
    }

    @Test
    void ampliarUnTopicoConDltHermanaAmpliaAmbasAlMismoTotal() throws Exception {
        crear("it.flujo", 2, Map.of("min.insync.replicas", "1"));
        crear("it.flujo.DLT", 2, Map.of("min.insync.replicas", "1"));

        mockMvc.perform(json(post("/api/kafka/topics/it.flujo/particiones"), "{\"total\":4}").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.particionesActuales").value(4))
                .andExpect(jsonPath("$.dltAmpliada").value("it.flujo.DLT"));

        esperarHasta("origen y DLT con 4 particiones", () -> servicio.obtenerTopico("it.flujo").particiones() == 4
                && servicio.obtenerTopico("it.flujo.DLT").particiones() == 4);
    }
}
