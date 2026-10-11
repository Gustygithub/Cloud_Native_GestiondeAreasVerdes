package com.areasverdes.reportes.outbox;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuración del Transactional Outbox (prefijo "outbox" en application.yml).
 *
 * @param programadoHabilitado  si false no corren el ciclo programado, la limpieza ni el monitor (tests)
 * @param envioInmediato        publicar apenas confirma la transacción (sin esperar el ciclo)
 * @param intervaloMs           ciclo del relay (red de seguridad)
 * @param timeoutConfirmMs      cuánto se espera el confirm del broker por evento
 * @param maxIntentos           intentos fallidos (nack/return/timeout) antes de pasar a FALLIDO
 * @param backoffMaximoMs       tope de la espera entre reintentos (2 s, 4 s, 8 s, … hasta este valor)
 * @param retencionEnviadosDias los ENVIADO más viejos que esto se borran
 * @param limpiezaIntervaloMs   cada cuánto corre la limpieza
 * @param alertaPendientesMs    antigüedad a partir de la cual un PENDIENTE genera alerta
 */
@ConfigurationProperties(prefix = "outbox")
public record OutboxProperties(
        @DefaultValue("true") boolean programadoHabilitado,
        @DefaultValue("true") boolean envioInmediato,
        @DefaultValue("2000") long intervaloMs,
        @DefaultValue("5000") long timeoutConfirmMs,
        @DefaultValue("10") int maxIntentos,
        @DefaultValue("60000") long backoffMaximoMs,
        @DefaultValue("7") int retencionEnviadosDias,
        @DefaultValue("3600000") long limpiezaIntervaloMs,
        @DefaultValue("60000") long alertaPendientesMs) {
}
