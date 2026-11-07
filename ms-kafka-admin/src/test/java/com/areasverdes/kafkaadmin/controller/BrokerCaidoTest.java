package com.areasverdes.kafkaadmin.controller;

import com.areasverdes.kafkaadmin.config.AzureAdJwtAuthenticationConverter;
import com.areasverdes.kafkaadmin.config.KafkaAdminConfig;
import com.areasverdes.kafkaadmin.config.KafkaAdminProperties;
import com.areasverdes.kafkaadmin.config.RestAccessDeniedHandler;
import com.areasverdes.kafkaadmin.config.RestAuthEntryPoint;
import com.areasverdes.kafkaadmin.config.SecurityConfig;
import com.areasverdes.kafkaadmin.service.KafkaAdminService;
import org.apache.kafka.clients.admin.AdminClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * KafkaAdminService REAL con un AdminClient que apunta a un puerto sin broker (localhost:1): las
 * llamadas cortan por el timeout acotado y la API responde 503 en vez de colgarse.
 */
@WebMvcTest({ClusterController.class, TopicAdminController.class})
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class,
        RestAccessDeniedHandler.class, KafkaAdminService.class, BrokerCaidoTest.ClienteSinBroker.class})
class BrokerCaidoTest {

    @TestConfiguration
    static class ClienteSinBroker {
        private final KafkaAdminProperties propiedades = new KafkaAdminProperties(500, 1500, List.of(), Map.of());

        @Bean
        KafkaAdminProperties kafkaAdminProperties() {
            return propiedades;
        }

        @Bean(destroyMethod = "close")
        AdminClient adminClientSinBroker() {
            return AdminClient.create(KafkaAdminConfig.propiedadesAdminClient(List.of("localhost:1"), "test-sin-broker", propiedades));
        }
    }

    @Autowired private MockMvc mockMvc;
    @MockBean private JwtDecoder jwtDecoder;

    private final RequestPostProcessor admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"));

    @Test
    void conElClusterCaidoLaConsultaDelClusterDevuelve503() throws Exception {
        mockMvc.perform(get("/api/kafka/cluster").with(admin))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.error").value("Service Unavailable"))
                .andExpect(jsonPath("$.message", containsString("Kafka")));
    }

    @Test
    void conElClusterCaidoCrearUnTopicoDevuelve503() throws Exception {
        mockMvc.perform(post("/api/kafka/topics").with(admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nombre\":\"demo.topico\",\"particiones\":1,\"factorReplicacion\":1}"))
                .andExpect(status().isServiceUnavailable());
    }
}
