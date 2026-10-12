package com.areasverdes.reportes.client;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Cliente resiliente hacia ms-areas. Valida que el área exista y obtiene su nombre
 * (que ms-reportes guarda como snapshot en el reporte). Reenvía el JWT del usuario para
 * que ms-areas también autentique la llamada.
 *
 * Es la implementación "http" de ValidadorArea (app.areas.consulta-modo=http); por defecto se usa
 * AreasRpcClient (Request/Reply sobre RabbitMQ).
 *
 * Resiliencia (config en application.yml, instancia "ms-areas"):
 *  - @Retry: reintenta ante fallos transitorios (no ante 404/EntityNotFound).
 *  - @CircuitBreaker: si ms-areas está caído, abre el circuito y falla rápido → 503.
 */
@Component
public class AreasClient implements ValidadorArea {

    private final RestClient areasRestClient;

    public AreasClient(RestClient areasRestClient) {
        this.areasRestClient = areasRestClient;
    }

    @Override
    @Retry(name = "ms-areas")
    @CircuitBreaker(name = "ms-areas", fallbackMethod = "fallbackObtenerArea")
    public AreaVerdeDto obtenerArea(Long areaVerdeId) {
        try {
            return areasRestClient.get()
                    .uri("/api/areas-verdes/{id}", areaVerdeId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenActual())
                    .retrieve()
                    .body(AreaVerdeDto.class);
        } catch (HttpClientErrorException.NotFound ex) {
            // 404 no es un fallo transitorio: el área simplemente no existe.
            throw new EntityNotFoundException("Área verde no encontrada: " + areaVerdeId);
        }
    }

    /** Se invoca solo ante fallos transitorios/5xx/circuito abierto (no ante 404). */
    @SuppressWarnings("unused")
    private AreaVerdeDto fallbackObtenerArea(Long areaVerdeId, Throwable t) {
        throw new ServicioNoDisponibleException(
                "El servicio de áreas verdes no está disponible en este momento. Intenta nuevamente.");
    }

    private String tokenActual() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth instanceof JwtAuthenticationToken jwtAuth) {
            return jwtAuth.getToken().getTokenValue();
        }
        return "";
    }
}
