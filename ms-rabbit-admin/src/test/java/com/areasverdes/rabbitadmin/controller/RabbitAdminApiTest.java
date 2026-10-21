package com.areasverdes.rabbitadmin.controller;

import com.areasverdes.rabbitadmin.ErroresDeBroker;
import com.areasverdes.rabbitadmin.config.AzureAdJwtAuthenticationConverter;
import com.areasverdes.rabbitadmin.config.ManagementProperties;
import com.areasverdes.rabbitadmin.config.RabbitAdminProperties;
import com.areasverdes.rabbitadmin.config.RestAccessDeniedHandler;
import com.areasverdes.rabbitadmin.config.RestAuthEntryPoint;
import com.areasverdes.rabbitadmin.config.SecurityConfig;
import com.areasverdes.rabbitadmin.service.RabbitAdminService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Queue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.ConnectException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * API de punta a punta (HTTP → controller → RabbitAdminService REAL → AmqpAdmin mockeado y API de gestión
 * simulada): valida los 400 de Bean Validation, el 404/409/503 de los errores de dominio y los protegidos.
 */
@WebMvcTest({QueueAdminController.class, ExchangeAdminController.class, BindingAdminController.class})
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class,
        RestAccessDeniedHandler.class, RabbitAdminService.class, RabbitAdminApiTest.Infraestructura.class})
class RabbitAdminApiTest {

    private static final String GESTION = "http://gestion";

    /** RestClient hacia una API de gestión simulada + las reglas de application.yml. */
    @TestConfiguration
    static class Infraestructura {
        private final RestClient.Builder builder = RestClient.builder().baseUrl(GESTION);
        private final MockRestServiceServer servidor = MockRestServiceServer.bindTo(builder).build();

        @Bean
        MockRestServiceServer servidorGestion() {
            return servidor;
        }

        @Bean(name = "managementRestClient")
        RestClient managementRestClient() {
            return builder.build();
        }

        @Bean
        RabbitAdminProperties rabbitAdminProperties() {
            return new RabbitAdminProperties(List.of("amq."), List.of("reportes.events", "reportes.mantenimiento.queue"));
        }

        @Bean
        ManagementProperties managementProperties() {
            return new ManagementProperties(GESTION, "guest", "guest", "/", 5000);
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private MockRestServiceServer gestion;

    @MockBean private AmqpAdmin amqpAdmin;
    @MockBean private JwtDecoder jwtDecoder;

    private final RequestPostProcessor admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"));

    @BeforeEach
    void reiniciar() {
        gestion.reset();
    }

    private void gestionResponde(String ruta, String json) {
        gestion.expect(requestTo(GESTION + ruta)).andExpect(method(HttpMethod.GET))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    private static org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder conCuerpo(
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String cuerpo) {
        return request.contentType(MediaType.APPLICATION_JSON).content(cuerpo);
    }

    // ------------------------------------------------------- validación (400)

    @Test
    void nombreVacioDevuelve400() throws Exception {
        mockMvc.perform(conCuerpo(post("/api/admin/queues"), "{\"name\":\"\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value(containsString("name:")));
        verifyNoInteractions(amqpAdmin);
    }

    @Test
    void nombreConCaracteresInvalidosDevuelve400() throws Exception {
        mockMvc.perform(conCuerpo(post("/api/admin/queues"), "{\"name\":\"cola con espacios/\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("solo admite letras")));
        mockMvc.perform(conCuerpo(post("/api/admin/exchanges"), "{\"name\":\"ex!\",\"type\":\"topic\"}").with(admin))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(amqpAdmin);
    }

    @Test
    void prefijoAmqDevuelve400() throws Exception {
        mockMvc.perform(conCuerpo(post("/api/admin/queues"), "{\"name\":\"amq.mia\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("amq.")));
        verifyNoInteractions(amqpAdmin);
    }

    @Test
    void tipoDeColaFueraDelEnumDevuelve400ConLosValoresValidos() throws Exception {
        mockMvc.perform(conCuerpo(post("/api/admin/queues"), "{\"name\":\"demo.queue\",\"type\":\"stream\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("classic, quorum")));
    }

    @Test
    void tipoDeExchangeFueraDelEnumODeFaltaDevuelve400() throws Exception {
        mockMvc.perform(conCuerpo(post("/api/admin/exchanges"), "{\"name\":\"demo.ex\",\"type\":\"raro\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("direct, topic, fanout, headers")));
        mockMvc.perform(conCuerpo(post("/api/admin/exchanges"), "{\"name\":\"demo.ex\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("type:")));
    }

    @Test
    void ttlYMaxLengthDebenSerMayoresQueCero() throws Exception {
        mockMvc.perform(conCuerpo(post("/api/admin/queues"), "{\"name\":\"demo.queue\",\"ttlMs\":0,\"maxLength\":-1}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("ttlMs")))
                .andExpect(jsonPath("$.message").value(containsString("maxLength")));
    }

    @Test
    void quorumNoDurableYDlrkSinDlxDevuelven400() throws Exception {
        mockMvc.perform(conCuerpo(post("/api/admin/queues"), "{\"name\":\"q1\",\"type\":\"quorum\",\"durable\":false}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("durable")));
        mockMvc.perform(conCuerpo(post("/api/admin/queues"), "{\"name\":\"q2\",\"deadLetterRoutingKey\":\"k\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("deadLetterExchange")));
    }

    @Test
    void routingKeyObligatoriaParaDirectYTopic() throws Exception {
        gestionResponde("/api/queues/%2F/demo.queue", "{\"name\":\"demo.queue\"}");
        gestionResponde("/api/exchanges/%2F/demo.topic", "{\"name\":\"demo.topic\",\"type\":\"topic\"}");

        mockMvc.perform(conCuerpo(post("/api/admin/bindings"), "{\"queue\":\"demo.queue\",\"exchange\":\"demo.topic\"}").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("routingKey es obligatoria")));
        verify(amqpAdmin, never()).declareBinding(any(Binding.class));
    }

    @Test
    void nombreInvalidoEnLaRutaYParametrosFaltantesDevuelven400() throws Exception {
        mockMvc.perform(delete("/api/admin/queues/{n}", "cola con espacios").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("solo admite letras")));
        mockMvc.perform(delete("/api/admin/bindings").param("queue", "demo.queue").with(admin))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("exchange")));
        mockMvc.perform(delete("/api/admin/queues/demo.queue").param("ifEmpty", "quizas").with(admin))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------ éxito y Location

    @Test
    void crearColaDevuelve201ConLocation() throws Exception {
        mockMvc.perform(conCuerpo(post("/api/admin/queues"),
                        "{\"name\":\"demo.queue\",\"type\":\"QUORUM\",\"deadLetterExchange\":\"demo.dlx\",\"ttlMs\":1000,\"maxLength\":10}").with(admin))
                .andExpect(status().isCreated())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Location", "http://localhost/api/admin/queues/demo.queue"))
                .andExpect(jsonPath("$.type").value("quorum"))
                .andExpect(jsonPath("$.arguments['x-dead-letter-exchange']").value("demo.dlx"));
        verify(amqpAdmin).declareQueue(any(Queue.class));
    }

    /** Como RabbitMQ: declarar de nuevo una cola con los MISMOS argumentos no falla (201); con otros, sí (409). */
    @Test
    void crearLaMismaColaDosVecesConLosMismosArgumentosEsIdempotenteYDevuelve201() throws Exception {
        String cuerpo = "{\"name\":\"demo.queue\",\"durable\":true,\"ttlMs\":60000}";

        for (int i = 0; i < 2; i++) {
            mockMvc.perform(conCuerpo(post("/api/admin/queues"), cuerpo).with(admin))
                    .andExpect(status().isCreated());
        }

        ArgumentCaptor<Queue> captor = ArgumentCaptor.forClass(Queue.class);
        verify(amqpAdmin, times(2)).declareQueue(captor.capture());
        assertThat(captor.getAllValues().get(0).getArguments()).isEqualTo(captor.getAllValues().get(1).getArguments());
        assertThat(captor.getAllValues().get(0).isDurable()).isEqualTo(captor.getAllValues().get(1).isDurable());
    }

    @Test
    void eliminarColaPropiaDevuelve204() throws Exception {
        gestionResponde("/api/queues/%2F/demo.queue", "{\"name\":\"demo.queue\"}");

        mockMvc.perform(delete("/api/admin/queues/demo.queue").param("ifUnused", "true").param("ifEmpty", "true").with(admin))
                .andExpect(status().isNoContent());
        verify(amqpAdmin).deleteQueue("demo.queue", true, true);
    }

    @Test
    void listarColasDevuelveElContenidoDeLaApiDeGestion() throws Exception {
        gestionResponde("/api/queues/%2F",
                "[{\"name\":\"reportes.mantenimiento.queue\",\"durable\":true,\"type\":\"classic\",\"messages\":2,\"consumers\":1,\"state\":\"running\",\"arguments\":{}}]");

        mockMvc.perform(get("/api/admin/queues").with(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("reportes.mantenimiento.queue"))
                .andExpect(jsonPath("$[0].messages").value(2))
                .andExpect(jsonPath("$[0].protegida").value(true));
    }

    // ------------------------------------------------ errores de dominio → HTTP

    @Test
    void recursoProtegidoNoSePuedeEliminar409() throws Exception {
        mockMvc.perform(delete("/api/admin/queues/reportes.mantenimiento.queue").with(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(containsString("topología del sistema")));
        mockMvc.perform(delete("/api/admin/exchanges/reportes.events").with(admin))
                .andExpect(status().isConflict());
        mockMvc.perform(delete("/api/admin/bindings").param("queue", "reportes.mantenimiento.queue")
                        .param("exchange", "areas.mantenimiento.exchange").param("routingKey", "mantenimiento.programado").with(admin))
                .andExpect(status().isConflict());

        verifyNoInteractions(amqpAdmin);
        gestion.verify();
    }

    @Test
    void recursoInexistenteDevuelve404() throws Exception {
        gestion.expect(requestTo(GESTION + "/api/queues/%2F/fantasma")).andRespond(withStatus(HttpStatus.NOT_FOUND));

        mockMvc.perform(delete("/api/admin/queues/fantasma").with(admin))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.message").value(containsString("fantasma")));
    }

    @Test
    void colaQueYaExisteConOtrosArgumentosDevuelve409() throws Exception {
        doThrow(ErroresDeBroker.cierreDeCanal(406, "PRECONDITION_FAILED - inequivalent arg 'x-message-ttl'"))
                .when(amqpAdmin).declareQueue(any(Queue.class));

        mockMvc.perform(conCuerpo(post("/api/admin/queues"), "{\"name\":\"demo.queue\",\"ttlMs\":5000}").with(admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").value(containsString("ya existe con otros argumentos")));
    }

    @Test
    void brokerCaidoDevuelve503() throws Exception {
        doThrow(new AmqpConnectException(new ConnectException("Connection refused")))
                .when(amqpAdmin).declareQueue(any(Queue.class));

        mockMvc.perform(conCuerpo(post("/api/admin/queues"), "{\"name\":\"demo.queue\"}").with(admin))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.message").value(containsString("no está disponible")));
    }

    @Test
    void apiDeGestionCaidaDevuelve503() throws Exception {
        gestion.expect(requestTo(GESTION + "/api/exchanges/%2F")).andRespond(withException(new IOException("Connection refused")));

        mockMvc.perform(get("/api/admin/exchanges").with(admin))
                .andExpect(status().isServiceUnavailable());
    }
}
