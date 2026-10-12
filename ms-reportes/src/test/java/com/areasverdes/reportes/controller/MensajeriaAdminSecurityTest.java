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
        when(dlqAdminService.reprocesar(anyInt())).thenReturn(new ResultadoReproceso(2, 0));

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
    void limiteFueraDeRangoDevuelve400() throws Exception {
        mockMvc.perform(get("/api/admin/dlq").param("limit", "0")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isBadRequest());
    }

    @Test
    void brokerCaidoDevuelve503() throws Exception {
        when(dlqAdminService.contar()).thenThrow(new AmqpConnectException(new ConnectException("Connection refused")));

        mockMvc.perform(get("/api/admin/dlq/count")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isServiceUnavailable());
    }
}
