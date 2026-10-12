package com.areasverdes.reportes.mensajeria;

import java.time.Instant;
import java.util.List;

/**
 * Una entrada del header {@code x-death} que RabbitMQ agrega al hacer dead-lettering.
 * Hay una entrada por cada par (cola, motivo); la más reciente va primero.
 *
 * @param queue       cola de la que salió el mensaje (p. ej. reportes.mantenimiento.queue)
 * @param reason      rejected (rechazado sin reencolar), expired (TTL) o maxlen (max-length)
 * @param count       cuántas veces murió en esa cola por ese motivo
 * @param time        cuándo ocurrió la primera vez
 * @param exchange    exchange al que se publicó ORIGINALMENTE
 * @param routingKeys routing keys ORIGINALES (no la de dead-letter)
 */
public record RegistroMuerte(
        String queue,
        String reason,
        long count,
        Instant time,
        String exchange,
        List<String> routingKeys) {
}
