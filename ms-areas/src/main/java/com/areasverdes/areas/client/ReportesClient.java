package com.areasverdes.areas.client;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.util.List;

/**
 * Cliente resiliente hacia ms-reportes. ms-areas lo usa para cambiar el estado de los
 * reportes asociados a un mantenimiento (al programarlo o completarlo). El endpoint
 * destino es idempotente, por lo que reintentar es seguro.
 *
 * NOTA: el flujo de mantenimientos (programar/completar) YA NO usa este cliente: ahora
 * publica eventos asíncronos en RabbitMQ (ver {@code event.MantenimientoEventPublisher}).
 * Se conserva como referencia del enfoque síncrono y por si se necesita una llamada directa.
 *
 * Resiliencia (config en application.yml, instancia "ms-reportes"):
 *  - @Retry: reintenta ante fallos transitorios (timeouts, 5xx).
 *  - @CircuitBreaker: si ms-reportes está caído, abre el circuito y falla rápido → 503.
 */
@Component
public class ReportesClient {

    private final RestClient reportesRestClient;

    public ReportesClient(RestClient reportesRestClient) {
        this.reportesRestClient = reportesRestClient;
    }

    @Retry(name = "ms-reportes")
    @CircuitBreaker(name = "ms-reportes", fallbackMethod = "fallbackCambiarEstado")
    public void cambiarEstadoLote(List<Long> reporteIds, String estado, Long mantenimientoId) {
        if (reporteIds == null || reporteIds.isEmpty()) {
            return;
        }
        reportesRestClient.patch()
                .uri("/api/reportes/estado")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenActual())
                .body(new EstadoReportesLotePayload(reporteIds, estado, mantenimientoId))
                .retrieve()
                .toBodilessEntity();
    }

    /** Se invoca ante fallos transitorios/5xx/circuito abierto. */
    @SuppressWarnings("unused")
    private void fallbackCambiarEstado(List<Long> reporteIds, String estado, Long mantenimientoId, Throwable t) {
        throw new ServicioNoDisponibleException(
                "El servicio de reportes no está disponible en este momento. La operación no se aplicó; intenta nuevamente.");
    }

    private String tokenActual() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            return jwtAuth.getToken().getTokenValue();
        }
        return "";
    }
}
