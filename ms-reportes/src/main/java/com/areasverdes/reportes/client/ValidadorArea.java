package com.areasverdes.reportes.client;

/**
 * Valida contra ms-areas que un área exista antes de crear un reporte y devuelve sus datos.
 * Dos implementaciones con el mismo contrato de errores, elegidas por app.areas.consulta-modo:
 *  - AreasRpcClient ("rabbit", por defecto): Request/Reply sobre RabbitMQ.
 *  - AreasClient ("http"): REST con Resilience4j y propagación del JWT.
 *
 * Errores: área inexistente → EntityNotFoundException (404); ms-areas no disponible →
 * ServicioNoDisponibleException (503).
 */
public interface ValidadorArea {

    AreaVerdeDto obtenerArea(Long areaVerdeId);
}
