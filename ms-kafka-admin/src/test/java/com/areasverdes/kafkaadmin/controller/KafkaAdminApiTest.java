package com.areasverdes.kafkaadmin.controller;

import com.areasverdes.kafkaadmin.config.AzureAdJwtAuthenticationConverter;
import com.areasverdes.kafkaadmin.config.RestAccessDeniedHandler;
import com.areasverdes.kafkaadmin.config.RestAuthEntryPoint;
import com.areasverdes.kafkaadmin.config.SecurityConfig;
import com.areasverdes.kafkaadmin.exception.BrokerNoDisponibleException;
import com.areasverdes.kafkaadmin.exception.ConflictoKafkaException;
import com.areasverdes.kafkaadmin.exception.RecursoNoEncontradoException;
import com.areasverdes.kafkaadmin.exception.RecursoProtegidoException;
import com.areasverdes.kafkaadmin.exception.SolicitudInvalidaException;
import com.areasverdes.kafkaadmin.service.KafkaAdminService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Capa HTTP con el servicio mockeado: los 400 de Bean Validation (antes de llegar a Kafka) y el
 * mapeo de las excepciones de dominio a 400/404/409/503 con el cuerpo de error uniforme.
 */
@WebMvcTest({ClusterController.class, TopicAdminController.class, ConsumerGroupAdminController.class})
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class, RestAccessDeniedHandler.class})
class KafkaAdminApiTest {

    @Autowired private MockMvc mockMvc;

    @MockBean private KafkaAdminService servicio;
    @MockBean private JwtDecoder jwtDecoder;

    private final RequestPostProcessor admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"));

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String cuerpo) {
        return request.contentType(MediaType.APPLICATION_JSON).content(cuerpo);
    }

    // ------------------------------------------------------- validación (400)

    @Test
    void nombreDeTopicoInvalidoDevuelve400() throws Exception {
        for (String nombre : new String[]{"con espacio", "ñandú", ".", "a".repeat(250)}) {
            mockMvc.perform(json(post("/api/kafka/topics"),
                            "{\"nombre\":\"" + nombre + "\",\"particiones\":1,\"factorReplicacion\":1}").with(admin))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.error").value("Bad Request"))
                    .andExpect(jsonPath("$.message", containsString("nombre")));
        }
        verifyNoInteractions(servicio);
    }

    @Test
    void particionesYFactorFueraDeRangoDevuelven400() throws Exception {
        mockMvc.perform(json(post("/api/kafka/topics"), "{\"nombre\":\"t\",\"particiones\":0,\"factorReplicacion\":1}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("particiones")));
        mockMvc.perform(json(post("/api/kafka/topics"), "{\"nombre\":\"t\",\"particiones\":1,\"factorReplicacion\":0}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("factorReplicacion")));
        mockMvc.perform(json(post("/api/kafka/topics"), "{\"nombre\":\"t\"}").with(admin))
                .andExpect(status().isBadRequest());
        mockMvc.perform(json(post("/api/kafka/topics/t/particiones"), "{\"total\":0}").with(admin))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(servicio);
    }

    @Test
    void pathVariableInvalidaDevuelve400() throws Exception {
        mockMvc.perform(get("/api/kafka/topics/mal$nombre").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("nombre")));
        mockMvc.perform(delete("/api/kafka/consumer-groups/grupo con espacio").with(admin))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(servicio);
    }

    @Test
    void estrategiaDeResetInvalidaDevuelve400ConLosValoresValidos() throws Exception {
        mockMvc.perform(json(post("/api/kafka/consumer-groups/g/reset-offsets"), "{\"topico\":\"t\",\"estrategia\":\"AL_PRINCIPIO\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("earliest, latest, offset, timestamp")));
        mockMvc.perform(json(post("/api/kafka/consumer-groups/g/reset-offsets"), "{\"topico\":\"t\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("estrategia")));
        mockMvc.perform(json(post("/api/kafka/consumer-groups/g/reset-offsets"), "{no es json").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("El cuerpo de la solicitud no es un JSON válido"));
        verifyNoInteractions(servicio);
    }

    // --------------------------------------------- errores de dominio → HTTP

    @Test
    void solicitudInvalidaDelServicioDevuelve400() throws Exception {
        when(servicio.crearTopico(any())).thenThrow(new SolicitudInvalidaException("factorReplicacion: 3 supera la cantidad de brokers del clúster (1)"));
        mockMvc.perform(json(post("/api/kafka/topics"), "{\"nombre\":\"t\",\"particiones\":1,\"factorReplicacion\":3}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("supera la cantidad de brokers")));
    }

    @Test
    void recursoInexistenteDevuelve404() throws Exception {
        when(servicio.obtenerTopico("no.existe")).thenThrow(new RecursoNoEncontradoException("El tópico 'no.existe' no existe"));
        mockMvc.perform(get("/api/kafka/topics/no.existe").with(admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").value("El tópico 'no.existe' no existe"))
                .andExpect(jsonPath("$.timestamp").exists());
    }

    @Test
    void conflictosYProtegidosDevuelven409() throws Exception {
        when(servicio.crearTopico(any())).thenThrow(new ConflictoKafkaException("El tópico 't' ya existe"));
        mockMvc.perform(json(post("/api/kafka/topics"), "{\"nombre\":\"t\",\"particiones\":1,\"factorReplicacion\":1}").with(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("El tópico 't' ya existe"));

        doThrow(new RecursoProtegidoException("'__consumer_offsets' es un tópico interno de Kafka"))
                .when(servicio).eliminarTopico("__consumer_offsets");
        mockMvc.perform(delete("/api/kafka/topics/__consumer_offsets").with(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Conflict"));
    }

    @Test
    void brokerCaidoDevuelve503() throws Exception {
        when(servicio.describirCluster()).thenThrow(new BrokerNoDisponibleException("El clúster Kafka no está disponible", null));
        mockMvc.perform(get("/api/kafka/cluster").with(admin))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.message").value("El clúster Kafka no está disponible"));
    }
}
