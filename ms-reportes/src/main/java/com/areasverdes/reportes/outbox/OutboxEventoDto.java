package com.areasverdes.reportes.outbox;

import java.time.Instant;

/** Vista de un evento del outbox para el panel (sin el payload completo). */
public record OutboxEventoDto(
        Long id,
        String exchange,
        String routingKey,
        String agregado,
        String estado,
        int intentos,
        String ultimoError,
        Instant creadoEn,
        Instant enviadoEn,
        Instant proximoIntentoEn) {

    static OutboxEventoDto from(OutboxEvento e) {
        return new OutboxEventoDto(e.getId(), e.getExchange(), e.getRoutingKey(), e.getAgregado(),
                e.getEstado().name(), e.getIntentos(), e.getUltimoError(), e.getCreadoEn(), e.getEnviadoEn(),
                e.getProximoIntentoEn());
    }
}
