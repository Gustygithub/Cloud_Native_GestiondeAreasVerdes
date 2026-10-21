package com.areasverdes.reportes.controller;

import com.areasverdes.reportes.config.AzureAdJwtAuthenticationConverter;
import com.areasverdes.reportes.config.RestAccessDeniedHandler;
import com.areasverdes.reportes.config.RestAuthEntryPoint;
import com.areasverdes.reportes.config.SecurityConfig;
import com.areasverdes.reportes.mensajeria.DlqAdminService;
import com.areasverdes.reportes.mensajeria.EstadoMensajeria;
import com.areasverdes.reportes.mensajeria.MensajeriaMonitor;
import com.areasverdes.reportes.mensajeria.ResultadoReproceso;
import com.areasverdes.reportes.mensajeria.SimuladorFalla;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.net.ConnectException;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Los endpoints de administración de mensajería son solo para Admin (401 sin token, 403 sin rol). */
@WebMvcTest({DlqAdminController.class, MensajeriaController.class, SimulacionFallaController.class})
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class, RestAccessDeniedHandler.class})
class MensajeriaAdminSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean private DlqAdminService dlqAdminService;
    @MockBean private MensajeriaMonitor monitor;
    @MockBean private SimuladorFalla simuladorFalla;
    @MockBean private JwtDecoder jwtDecoder;

    private static final List<MockHttpServletRequestBuilder> ENDPOINTS_ADMIN = List.of(
            get("/api/admin/dlq/count"),
            get("/api/admin/dlq"),
            post("/api/admin/dlq/reprocesar"),
            delete("/api/admin/dlq"),
            get("/api/admin/mensajeria/estado"),
            get("/api/admin/dlq/simular-falla"),
            post("/api/admin/dlq/simular-falla").param("activo", "true"));

    @Test
    void sinTokenDevuelve401() throws Exception {
        mockMvc.perform(get("/api/admin/dlq/count")).andExpect(status().isUnauthorized());
    }

    @Test
    void ciudadanoRecibe403EnTodosLosEndpointsDeAdministracion() throws Exception {
        for (MockHttpServletRequestBuilder request : ENDPOINTS_ADMIN) {
            mockMvc.perform(request.with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Ciudadano"))))
                    .andExpect(status().isForbidden());
        }
        verifyNoInteractions(dlqAdminService, monitor);
        verify(simuladorFalla, never()).setActivo(anyBoolean());
    }

    @Test
    void adminPuedeReprocesar() throws Exception {
        when(dlqAdminService.reprocesar(anyInt(), any())).thenReturn(new ResultadoReproceso(2, 0));

        mockMvc.perform(post("/api/admin/dlq/reprocesar").param("limit", "50")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reprocesados").value(2));
    }

    @Test
    void adminVeElEstadoDeLaMensajeria() throws Exception {
        when(monitor.revisar()).thenReturn(new EstadoMensajeria(Instant.now(), true, List.of(), List.of("[ALERTA] DLQ con 1 mensajes sin procesar")));

        mockMvc.perform(get("/api/admin/mensajeria/estado")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alertas[0]").value("[ALERTA] DLQ con 1 mensajes sin procesar"));
    }

    @Test
    void sinColaElConteoAbarcaTodasLasDlqYMantieneLosCamposQueLeeElPanel() throws Exception {
        when(dlqAdminService.contarPorDlq(null)).thenReturn(new java.util.LinkedHashMap<>(
                java.util.Map.of("reportes.mantenimiento.queue.dlq", 2L)));

        mockMvc.perform(get("/api/admin/dlq/count")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cola").value("todas"))
                .andExpect(jsonPath("$.mensajes").value(2))
                .andExpect(jsonPath("$.colas['reportes.mantenimiento.queue.dlq']").value(2));
    }

    @Test
    void conColaElConteoYLasAccionesSeLimitanAEsaDlq() throws Exception {
        when(dlqAdminService.contarPorDlq("cuadrilla.poda.queue.dlq")).thenReturn(new java.util.LinkedHashMap<>(
                java.util.Map.of("cuadrilla.poda.queue.dlq", 4L)));
        when(dlqAdminService.purgar("cuadrilla.poda.queue.dlq")).thenReturn(4);
        when(dlqAdminService.reprocesar(10, "cuadrilla.poda.queue.dlq")).thenReturn(new ResultadoReproceso(1, 0));
        var admin = jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"));

        mockMvc.perform(get("/api/admin/dlq/count").param("cola", "cuadrilla.poda.queue.dlq").with(admin))
                .andExpect(jsonPath("$.cola").value("cuadrilla.poda.queue.dlq"))
                .andExpect(jsonPath("$.mensajes").value(4));
        mockMvc.perform(post("/api/admin/dlq/reprocesar").param("limit", "10").param("cola", "cuadrilla.poda.queue.dlq").with(admin))
                .andExpect(jsonPath("$.reprocesados").value(1));
        mockMvc.perform(delete("/api/admin/dlq").param("cola", "cuadrilla.poda.queue.dlq").with(admin))
                .andExpect(jsonPath("$.eliminados").value(4));
    }

    @Test
    void unaColaDesconocidaDevuelve404() throws Exception {
        when(dlqAdminService.listar(anyInt(), any())).thenThrow(
                new com.areasverdes.reportes.mensajeria.DlqNoEncontradaException("otra.queue", List.of("a.dlq")));

        mockMvc.perform(get("/api/admin/dlq").param("cola", "otra.queue")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("otra.queue")));
    }

    @Test
    void limiteFueraDeRangoDevuelve400() throws Exception {
        mockMvc.perform(get("/api/admin/dlq").param("limit", "0")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void brokerCaidoDevuelve503() throws Exception {
        when(dlqAdminService.contarPorDlq(any())).thenThrow(new AmqpConnectException(new ConnectException("Connection refused")));

        mockMvc.perform(get("/api/admin/dlq/count")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isServiceUnavailable());
    }
}
