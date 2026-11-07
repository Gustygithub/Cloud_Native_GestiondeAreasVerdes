package com.areasverdes.metricas.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** Reloj de prueba que se puede adelantar a mano (ventana deslizante, tiempos de resolución). */
class RelojAjustable extends Clock {

    private volatile Instant ahora;

    RelojAjustable(Instant inicio) {
        this.ahora = inicio;
    }

    void avanzar(Duration duracion) {
        ahora = ahora.plus(duracion);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return ahora;
    }
}
