package com.pedidos360.controller;

import com.pedidos360.config.AzureAdJwtAuthenticationConverter;
import com.pedidos360.config.RestAccessDeniedHandler;
import com.pedidos360.config.RestAuthEntryPoint;
import com.pedidos360.config.SecurityConfig;
import com.pedidos360.service.PedidoService;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifica los códigos de estado que exige la rúbrica:
 *  - 401 sin token (o token inválido)
 *  - 403 con token válido pero sin el rol/scope requerido
 *  - 200 con token válido y rol correcto
 * El JwtDecoder real (que llamaría a Azure AD por red) se reemplaza por un mock:
 * spring-security-test inyecta el Authentication directamente con jwt(), sin decodificar nada.
 */
@WebMvcTest(PedidoController.class)
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class, RestAccessDeniedHandler.class})
class PedidoControllerSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private PedidoService pedidoService;

    @MockBean
    private JwtDecoder jwtDecoder;

    @Test
    void sinTokenDevuelve401() throws Exception {
        mockMvc.perform(get("/api/pedidos"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void conRolInsuficienteDevuelve403() throws Exception {
        mockMvc.perform(delete("/api/pedidos/1")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Operador"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void conRolCorrectoDevuelve200() throws Exception {
        when(pedidoService.listarPedidos()).thenReturn(List.of());

        mockMvc.perform(get("/api/pedidos")
                        .with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))))
                .andExpect(status().isOk());
    }
}
