package com.areasverdes.kafkaadmin.controller;

import com.areasverdes.kafkaadmin.config.AzureAdJwtAuthenticationConverter;
import com.areasverdes.kafkaadmin.config.RestAccessDeniedHandler;
import com.areasverdes.kafkaadmin.config.RestAuthEntryPoint;
import com.areasverdes.kafkaadmin.config.SecurityConfig;
import com.areasverdes.kafkaadmin.dto.ConfigsActualizadasResponse;
import com.areasverdes.kafkaadmin.dto.EstrategiaReset;
import com.areasverdes.kafkaadmin.dto.ParticionesResponse;
import com.areasverdes.kafkaadmin.dto.ResetOffsetsResponse;
import com.areasverdes.kafkaadmin.dto.TopicCreadoResponse;
import com.areasverdes.kafkaadmin.dto.VerificacionPlataformaResponse;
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

import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Los 12 endpoints de administración de Kafka son solo para Admin: 401 sin token, 403 con rol
 * Ciudadano (el servicio ni se toca) y 2xx con rol Admin. El health check, en cambio, es público.
 */
@WebMvcTest({ClusterController.class, TopicAdminController.class, ConsumerGroupAdminController.class, HealthController.class})
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class, RestAccessDeniedHandler.class})
class KafkaAdminSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean private KafkaAdminService servicio;
    @MockBean private JwtDecoder jwtDecoder;

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String cuerpo) {
        return request.contentType(MediaType.APPLICATION_JSON).content(cuerpo);
    }

    private static List<MockHttpServletRequestBuilder> endpoints() {
        return List.of(
                get("/api/kafka/cluster"),
                get("/api/kafka/topics"),
                get("/api/kafka/topics/demo.topico"),
                json(post("/api/kafka/topics"), "{\"nombre\":\"demo.topico\",\"particiones\":3,\"factorReplicacion\":1}"),
                json(patch("/api/kafka/topics/demo.topico/configs"), "{\"retention.ms\":\"3600000\"}"),
                json(post("/api/kafka/topics/demo.topico/particiones"), "{\"total\":6}"),
                delete("/api/kafka/topics/demo.topico"),
                get("/api/kafka/consumer-groups"),
                get("/api/kafka/consumer-groups/demo-grupo"),
                json(post("/api/kafka/consumer-groups/demo-grupo/reset-offsets"),
                        "{\"topico\":\"demo.topico\",\"estrategia\":\"EARLIEST\"}"),
                delete("/api/kafka/consumer-groups/demo-grupo"));
    }

    @Test
    void sinTokenTodosLosEndpointsDevuelven401() throws Exception {
        for (MockHttpServletRequestBuilder request : endpoints()) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));
        }
        verifyNoInteractions(servicio);
    }

    @Test
    void conRolCiudadanoTodosLosEndpointsDevuelven403() throws Exception {
        for (MockHttpServletRequestBuilder request : endpoints()) {
            mockMvc.perform(request.with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Ciudadano"))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.status").value(403));
        }
        verifyNoInteractions(servicio);
    }

    @Test
    void conRolAdminLosEndpointsRespondenConSuCodigo() throws Exception {
        when(servicio.crearTopico(any())).thenReturn(new TopicCreadoResponse("demo.topico", 3, 1, Map.of()));
        when(servicio.actualizarConfigs(eq("demo.topico"), anyMap()))
                .thenReturn(new ConfigsActualizadasResponse("demo.topico", Map.of("retention.ms", "3600000"), List.of()));
        when(servicio.ampliarParticiones(eq("demo.topico"), anyInt())).thenReturn(new ParticionesResponse("demo.topico", 3, 6, null));
        when(servicio.verificarPlataforma()).thenReturn(new VerificacionPlataformaResponse(true, List.of()));
        when(servicio.resetearOffsets(eq("demo-grupo"), any()))
                .thenReturn(new ResetOffsetsResponse("demo-grupo", "demo.topico", EstrategiaReset.EARLIEST, List.of()));

        var admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))
                .jwt(j -> j.claim("preferred_username", "admin@areasverdes.cl"));

        mockMvc.perform(get("/api/kafka/cluster").with(admin)).andExpect(status().isOk());
        mockMvc.perform(get("/api/kafka/topics").with(admin)).andExpect(status().isOk());
        mockMvc.perform(get("/api/kafka/topics/demo.topico").with(admin)).andExpect(status().isOk());
        mockMvc.perform(get("/api/kafka/topics/plataforma/verificacion").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cumple").value(true));
        mockMvc.perform(json(post("/api/kafka/topics"), "{\"nombre\":\"demo.topico\",\"particiones\":3,\"factorReplicacion\":1}").with(admin))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "http://localhost/api/kafka/topics/demo.topico"))
                .andExpect(jsonPath("$.nombre").value("demo.topico"));
        mockMvc.perform(json(patch("/api/kafka/topics/demo.topico/configs"), "{\"retention.ms\":\"3600000\"}").with(admin))
                .andExpect(status().isOk());
        mockMvc.perform(json(post("/api/kafka/topics/demo.topico/particiones"), "{\"total\":6}").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.particionesActuales").value(6));
        mockMvc.perform(delete("/api/kafka/topics/demo.topico").with(admin)).andExpect(status().isNoContent());
        mockMvc.perform(get("/api/kafka/consumer-groups").with(admin)).andExpect(status().isOk());
        mockMvc.perform(get("/api/kafka/consumer-groups/demo-grupo").with(admin)).andExpect(status().isOk());
        mockMvc.perform(json(post("/api/kafka/consumer-groups/demo-grupo/reset-offsets"),
                        "{\"topico\":\"demo.topico\",\"estrategia\":\"earliest\"}").with(admin))
                .andExpect(status().isOk());
        mockMvc.perform(delete("/api/kafka/consumer-groups/demo-grupo").with(admin)).andExpect(status().isNoContent());

        verify(servicio).listarTopicos(false);
        verify(servicio).eliminarTopico("demo.topico");
        verify(servicio).eliminarConsumerGroup("demo-grupo");
    }

    @Test
    void elHealthCheckEsPublico() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("ms-kafka-admin"));
    }
}
