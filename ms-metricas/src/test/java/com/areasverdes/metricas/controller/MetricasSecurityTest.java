package com.areasverdes.metricas.controller;

import com.areasverdes.metricas.config.AzureAdJwtAuthenticationConverter;
import com.areasverdes.metricas.config.RestAccessDeniedHandler;
import com.areasverdes.metricas.config.RestAuthEntryPoint;
import com.areasverdes.metricas.config.SecurityConfig;
import com.areasverdes.metricas.dto.EstadoSimuladorResponse;
import com.areasverdes.metricas.dto.MensajeInvalidoResponse;
import com.areasverdes.metricas.dto.MetricasGlobalesResponse;
import com.areasverdes.metricas.exception.ConflictoSimuladorException;
import com.areasverdes.metricas.exception.KafkaDeshabilitadoException;
import com.areasverdes.metricas.exception.SolicitudInvalidaException;
import com.areasverdes.metricas.service.MetricasService;
import com.areasverdes.metricas.service.MetricasStreamService;
import com.areasverdes.metricas.simulador.SimuladorEventosService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Los endpoints de métricas y del simulador son solo para Admin: 401 sin token, 403 con rol
 * Ciudadano (los servicios ni se tocan) y 2xx con rol Admin. El health check es público.
 */
@WebMvcTest({MetricasController.class, SimuladorController.class, HealthController.class})
@Import({SecurityConfig.class, AzureAdJwtAuthenticationConverter.class, RestAuthEntryPoint.class, RestAccessDeniedHandler.class})
class MetricasSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @MockBean private MetricasService metricasService;
    @MockBean private MetricasStreamService streamService;
    @MockBean private SimuladorEventosService simulador;
    @MockBean private JwtDecoder jwtDecoder;

    private static final EstadoSimuladorResponse ESTADO =
            new EstadoSimuladorResponse(true, 50, 30, Instant.now(), Instant.now().plusSeconds(30), 0, 0, 500);

    private static JwtRequestPostProcessor admin() {
        return jwt().authorities(new SimpleGrantedAuthority("ROLE_Admin"))
                .jwt(j -> j.claim("preferred_username", "admin@areasverdes.cl"));
    }

    private static List<MockHttpServletRequestBuilder> endpoints() {
        return List.of(
                get("/api/metricas"),
                get("/api/metricas/areas"),
                get("/api/metricas/stream"),
                get("/api/metricas/simulador"),
                post("/api/metricas/simulador/iniciar").param("eventosPorSegundo", "50").param("duracionSegundos", "30"),
                post("/api/metricas/simulador/detener"),
                post("/api/metricas/simulador/invalido"));
    }

    @Test
    void sinTokenTodosLosEndpointsDevuelven401() throws Exception {
        for (MockHttpServletRequestBuilder request : endpoints()) {
            mockMvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));
        }
        verifyNoInteractions(metricasService, streamService, simulador);
    }

    @Test
    void conRolCiudadanoTodosLosEndpointsDevuelven403() throws Exception {
        for (MockHttpServletRequestBuilder request : endpoints()) {
            mockMvc.perform(request.with(jwt().authorities(new SimpleGrantedAuthority("ROLE_Ciudadano"))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.status").value(403));
        }
        verifyNoInteractions(metricasService, streamService, simulador);
    }

    @Test
    void conRolAdminLosEndpointsRespondenConSuCodigo() throws Exception {
        when(metricasService.metricasGlobales()).thenReturn(new MetricasGlobalesResponse(10, 1, 5, 10, 0, Map.of("REPORTE_CREADO", 10L),
                10, Map.of("PENDIENTE", 10L), Map.of("BASURA", 10L), Map.of(1L, 10L), 0, 0, 0, null, 0, Map.of(), List.of(), null, List.of(), Instant.now()));
        when(metricasService.metricasPorArea()).thenReturn(List.of());
        when(streamService.suscribir()).thenReturn(new SseEmitter(1000L));
        when(simulador.estado()).thenReturn(ESTADO);
        when(simulador.iniciar(50, 30)).thenReturn(ESTADO);
        when(simulador.detener()).thenReturn(ESTADO);
        when(simulador.publicarInvalido("json")).thenReturn(new MensajeInvalidoResponse("json",
                "areasverdes.reportes.eventos", "1", "{roto", "areasverdes.reportes.eventos.DLT", "publicado"));

        mockMvc.perform(get("/api/metricas").with(admin()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalEventosProcesados").value(10))
                .andExpect(jsonPath("$.reportesPorEstado.PENDIENTE").value(10));
        mockMvc.perform(get("/api/metricas/areas").with(admin())).andExpect(status().isOk());
        mockMvc.perform(get("/api/metricas/stream").with(admin())).andExpect(request().asyncStarted());
        mockMvc.perform(get("/api/metricas/simulador").with(admin()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.activo").value(true));
        mockMvc.perform(post("/api/metricas/simulador/iniciar").param("eventosPorSegundo", "50")
                        .param("duracionSegundos", "30").with(admin()))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.eventosPorSegundo").value(50));
        mockMvc.perform(post("/api/metricas/simulador/detener").with(admin())).andExpect(status().isOk());
        mockMvc.perform(post("/api/metricas/simulador/invalido").with(admin()))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.topicoDltEsperado").value("areasverdes.reportes.eventos.DLT"));
    }

    @Test
    void erroresDelSimuladorUsanElFormatoComun() throws Exception {
        when(simulador.iniciar(anyInt(), anyInt())).thenThrow(new SolicitudInvalidaException("eventosPorSegundo: debe estar entre 1 y 500"));
        mockMvc.perform(post("/api/metricas/simulador/iniciar").param("eventosPorSegundo", "9999").with(admin()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("eventosPorSegundo: debe estar entre 1 y 500"));

        mockMvc.perform(post("/api/metricas/simulador/iniciar").param("eventosPorSegundo", "abc").with(admin()))
                .andExpect(status().isBadRequest());

        when(simulador.detener()).thenThrow(new ConflictoSimuladorException("ya corre"));
        mockMvc.perform(post("/api/metricas/simulador/detener").with(admin())).andExpect(status().isConflict());

        when(simulador.publicarInvalido(anyString())).thenThrow(new KafkaDeshabilitadoException("deshabilitado"));
        mockMvc.perform(post("/api/metricas/simulador/invalido").with(admin())).andExpect(status().isServiceUnavailable());
    }

    @Test
    void elHealthCheckEsPublico() throws Exception {
        mockMvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("ms-metricas"));
    }
}
