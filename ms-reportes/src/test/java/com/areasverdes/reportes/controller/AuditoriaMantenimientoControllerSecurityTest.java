package com.areasverdes.reportes.controller;

import com.areasverdes.reportes.auditoria.AuditoriaMantenimientoService;
import com.areasverdes.reportes.config.AzureAdJwtAuthenticationConverter;
import com.areasverdes.reportes.config.RestAccessDeniedHandler;
import com.areasverdes.reportes.config.RestAuthEntryPoint;
import com.areasverdes.reportes.config.SecurityConfig;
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

/** GET /api/reportes/auditoria-mantenimientos: 401 sin token, 403 Ciudadano, 200 Admin, 400 limit fuera de rango. */
@WebMvcTest(AuditoriaMantenimientoController.class)
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class, RestAccessDeniedHandler.class})
class AuditoriaMantenimientoControllerSecurityTest {

    private static final String URL = "/api/reportes/auditoria-mantenimientos";

    @Autowired private MockMvc mockMvc;
    @MockBean private AuditoriaMantenimientoService auditoriaService;
    @MockBean private JwtDecoder jwtDecoder;

    @Test
    void sinTokenDevuelve401() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }

    @Test
    void ciudadanoDevuelve403() throws Exception {
        mockMvc.perform(get(URL).with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Ciudadano"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminDevuelve200() throws Exception {
        when(auditoriaService.ultimos(50)).thenReturn(List.of());
        mockMvc.perform(get(URL).with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isOk());
    }

    @Test
    void limitFueraDeRangoDevuelve400() throws Exception {
        mockMvc.perform(get(URL).param("limit", "0")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isBadRequest());
    }
}
