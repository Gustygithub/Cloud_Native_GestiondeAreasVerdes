package com.areasverdes.reportes.controller;

import com.areasverdes.reportes.config.AzureAdJwtAuthenticationConverter;
import com.areasverdes.reportes.config.RestAccessDeniedHandler;
import com.areasverdes.reportes.config.RestAuthEntryPoint;
import com.areasverdes.reportes.config.SecurityConfig;
import com.areasverdes.reportes.service.ReporteService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Códigos de estado exigidos por la rúbrica en ms-reportes:
 *  - 401 sin token, 403 con rol insuficiente, 200 con rol correcto.
 * El JwtDecoder real (que iría a Azure por red) se reemplaza por un mock.
 */
@WebMvcTest(ReporteController.class)
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class, RestAccessDeniedHandler.class})
class ReporteControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private ReporteService reporteService;

    @MockBean
    private JwtDecoder jwtDecoder;

    @Test
    void sinTokenDevuelve401() throws Exception {
        mockMvc.perform(get("/api/reportes"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void ciudadanoNoPuedeVerElListadoCompletoDevuelve403() throws Exception {
        mockMvc.perform(get("/api/reportes")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Ciudadano"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminPuedeVerElListadoCompletoDevuelve200() throws Exception {
        when(reporteService.listarTodos()).thenReturn(List.of());

        mockMvc.perform(get("/api/reportes")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isOk());
    }

    @Test
    void ciudadanoPuedeVerSusPropiosReportesDevuelve200() throws Exception {
        when(reporteService.listarPorCiudadano(org.mockito.ArgumentMatchers.anyString())).thenReturn(List.of());

        mockMvc.perform(get("/api/reportes/mios")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Ciudadano"))))
                .andExpect(status().isOk());
    }
}
