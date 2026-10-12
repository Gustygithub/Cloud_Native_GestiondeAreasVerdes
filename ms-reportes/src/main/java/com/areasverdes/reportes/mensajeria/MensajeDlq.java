package com.areasverdes.reportes.mensajeria;

import java.util.List;

/**
 * Vista de un mensaje de la DLQ, leído sin consumirlo.
 *
 * @param body               JSON parseado si se pudo; si no, el texto tal cual
 * @param exchangeOriginal   de x-death: exchange al que se publicó originalmente (informativo)
 * @param routingKeyOriginal de x-death: routing key original (informativo). Al reprocesar NO se usa:
 *                           el mensaje vuelve solo a la cola donde murió (x-death[0].queue).
 */
public record MensajeDlq(
        String messageId,
        String contentType,
        Object body,
        String exchangeOriginal,
        String routingKeyOriginal,
        List<RegistroMuerte> xDeath) {
}
