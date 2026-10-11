package com.areasverdes.reportes.outbox;

/** PENDIENTE → (confirm ack) → ENVIADO; tras N intentos fallidos → FALLIDO (se reintenta a mano). */
public enum EstadoOutbox {
    PENDIENTE,
    ENVIADO,
    FALLIDO
}
