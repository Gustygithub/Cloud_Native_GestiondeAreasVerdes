package com.areasverdes.rabbitadmin.controller;

import com.areasverdes.rabbitadmin.config.AzureAdJwtAuthenticationConverter;
import com.areasverdes.rabbitadmin.config.RestAccessDeniedHandler;
import com.areasverdes.rabbitadmin.config.RestAuthEntryPoint;
import com.areasverdes.rabbitadmin.config.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Sin CORS_ALLOWED_ORIGINS, el valor por defecto del application.yml deja pasar al frontend local. */
@WebMvcTest(HealthController.class)
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class, RestAccessDeniedHandler.class})
class CorsPorDefectoTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private JwtDecoder jwtDecoder;

    @Test
    void elFrontendLocalEstaPermitidoPorDefecto() throws Exception {
        mockMvc.perform(get("/api/health").header("Origin", "http://localhost:4200"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:4200"));
    }

    @Test
    void otroOrigenNoEstaPermitidoPorDefecto() throws Exception {
        mockMvc.perform(get("/api/health").header("Origin", "https://intruso.example.com"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
