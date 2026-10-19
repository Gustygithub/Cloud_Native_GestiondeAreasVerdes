package com.areasverdes.rabbitadmin.controller;

import com.areasverdes.rabbitadmin.config.AzureAdJwtAuthenticationConverter;
import com.areasverdes.rabbitadmin.config.RestAccessDeniedHandler;
import com.areasverdes.rabbitadmin.config.RestAuthEntryPoint;
import com.areasverdes.rabbitadmin.config.SecurityConfig;
import com.areasverdes.rabbitadmin.dto.BindingResponse;
import com.areasverdes.rabbitadmin.dto.ExchangeResponse;
import com.areasverdes.rabbitadmin.dto.QueueResponse;
import com.areasverdes.rabbitadmin.service.RabbitAdminService;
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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Los 9 endpoints de administración son solo para Admin: 401 sin token, 403 con rol Ciudadano
 * (el servicio ni se toca) y 2xx con rol Admin. El health check, en cambio, es público.
 */
@WebMvcTest({QueueAdminController.class, ExchangeAdminController.class, BindingAdminController.class, HealthController.class})
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class, RestAccessDeniedHandler.class})
class RabbitAdminSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean private RabbitAdminService servicio;
    @MockBean private JwtDecoder jwtDecoder;

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String cuerpo) {
        return request.contentType(MediaType.APPLICATION_JSON).content(cuerpo);
    }

    private static List<MockHttpServletRequestBuilder> endpoints() {
        return List.of(
                json(post("/api/admin/queues"), "{\"name\":\"demo.queue\"}"),
                get("/api/admin/queues"),
                get("/api/admin/queues/demo.queue"),
                delete("/api/admin/queues/demo.queue"),
                json(post("/api/admin/exchanges"), "{\"name\":\"demo.exchange\",\"type\":\"topic\"}"),
                get("/api/admin/exchanges"),
                delete("/api/admin/exchanges/demo.exchange"),
                json(post("/api/admin/bindings"), "{\"queue\":\"demo.queue\",\"exchange\":\"demo.exchange\",\"routingKey\":\"k\"}"),
                get("/api/admin/bindings").param("queue", "demo.queue"),
                delete("/api/admin/bindings").param("queue", "demo.queue").param("exchange", "demo.exchange").param("routingKey", "k"));
    }

    @Test
    void sinTokenTodosLosEndpointsDevuelven401() throws Exception {
        for (MockHttpServletRequestBuilder request : endpoints()) {
            mockMvc.perform(request).andExpect(status().isUnauthorized());
        }
        verifyNoInteractions(servicio);
    }

    @Test
    void conRolCiudadanoTodosLosEndpointsDevuelven403() throws Exception {
        for (MockHttpServletRequestBuilder request : endpoints()) {
            mockMvc.perform(request.with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Ciudadano"))))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(servicio);
    }

    @Test
    void conRolAdminLosEndpointsRespondenConSuCodigo() throws Exception {
        when(servicio.crearCola(any())).thenReturn(new QueueResponse("demo.queue", true, "classic", 0, 0, null, Map.of(), false));
        when(servicio.obtenerCola("demo.queue")).thenReturn(new QueueResponse("demo.queue", true, "classic", 0, 0, "running", Map.of(), false));
        when(servicio.crearExchange(any())).thenReturn(new ExchangeResponse("demo.exchange", "topic", true, false));
        when(servicio.crearBinding(any())).thenReturn(new BindingResponse("demo.queue", "demo.exchange", "k", false));

        var admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin")).jwt(j -> j.claim("preferred_username", "admin@areasverdes.cl"));

        mockMvc.perform(json(post("/api/admin/queues"), "{\"name\":\"demo.queue\"}").with(admin))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", "http://localhost/api/admin/queues/demo.queue"))
                .andExpect(jsonPath("$.name").value("demo.queue"));
        mockMvc.perform(get("/api/admin/queues").with(admin)).andExpect(status().isOk());
        mockMvc.perform(get("/api/admin/queues/demo.queue").with(admin)).andExpect(status().isOk());
        mockMvc.perform(delete("/api/admin/queues/demo.queue").with(admin)).andExpect(status().isNoContent());

        mockMvc.perform(json(post("/api/admin/exchanges"), "{\"name\":\"demo.exchange\",\"type\":\"topic\"}").with(admin))
                .andExpect(status().isCreated());
        mockMvc.perform(get("/api/admin/exchanges").with(admin)).andExpect(status().isOk());
        mockMvc.perform(delete("/api/admin/exchanges/demo.exchange").with(admin)).andExpect(status().isNoContent());

        mockMvc.perform(json(post("/api/admin/bindings"), "{\"queue\":\"demo.queue\",\"exchange\":\"demo.exchange\",\"routingKey\":\"k\"}").with(admin))
                .andExpect(status().isCreated());
        mockMvc.perform(get("/api/admin/bindings").param("queue", "demo.queue").with(admin)).andExpect(status().isOk());
        mockMvc.perform(delete("/api/admin/bindings").param("queue", "demo.queue").param("exchange", "demo.exchange")
                        .param("routingKey", "k").with(admin))
                .andExpect(status().isNoContent());
    }

    @Test
    void elHealthCheckEsPublico() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("ms-rabbit-admin"));
    }
}
