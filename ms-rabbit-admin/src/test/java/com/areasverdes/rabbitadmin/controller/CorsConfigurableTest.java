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
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Los orígenes CORS salen de security.cors.allowed-origins (aquí, la forma en que llega
 * CORS_ALLOWED_ORIGINS: lista separada por comas, con espacios). Que localhost:4200 NO figure en la
 * lista y quede rechazado demuestra que el origen no está escrito en el código.
 */
@WebMvcTest(HealthController.class)
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class, RestAccessDeniedHandler.class})
@TestPropertySource(properties = "security.cors.allowed-origins=https://admin.areasverdes.cl, https://panel.areasverdes.cl")
class CorsConfigurableTest {

    private static final String ORIGEN_1 = "https://admin.areasverdes.cl";
    private static final String ORIGEN_2 = "https://panel.areasverdes.cl";

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private JwtDecoder jwtDecoder;

    @Test
    void cadaOrigenConfiguradoRecibeAccessControlAllowOrigin() throws Exception {
        for (String origen : new String[]{ORIGEN_1, ORIGEN_2}) {
            mockMvc.perform(get("/api/health").header("Origin", origen))
                    .andExpect(status().isOk())
                    .andExpect(header().string("Access-Control-Allow-Origin", origen));
        }
    }

    @Test
    void unOrigenNoListadoNoRecibeElHeader() throws Exception {
        mockMvc.perform(get("/api/health").header("Origin", "https://intruso.example.com"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void elOrigenDeDesarrolloYaNoEstaPermitidoSiNoSeConfigura() throws Exception {
        mockMvc.perform(get("/api/health").header("Origin", "http://localhost:4200"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    @Test
    void elPreflightDeUnOrigenConfiguradoSeAceptaSinToken() throws Exception {
        mockMvc.perform(options("/api/admin/queues")
                        .header("Origin", ORIGEN_1)
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "authorization,content-type"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", ORIGEN_1));
    }

    @Test
    void elPreflightDeUnOrigenNoListadoSeRechaza() throws Exception {
        mockMvc.perform(options("/api/admin/queues")
                        .header("Origin", "https://intruso.example.com")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
}
