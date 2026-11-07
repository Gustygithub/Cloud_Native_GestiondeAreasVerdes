package com.areasverdes.metricas.service;

import java.time.Instant;

/**
 * Cuenta eventos en una ventana deslizante de N segundos usando un buffer circular de
 * contadores por segundo: memoria constante aunque lleguen cientos de eventos por segundo.
 */
class VentanaDeslizante {

    private final int segundos;
    private final long[] conteos;
    private final long[] segundoDeCadaCasilla;

    VentanaDeslizante(int segundos) {
        this.segundos = segundos;
        this.conteos = new long[segundos];
        this.segundoDeCadaCasilla = new long[segundos];
        java.util.Arrays.fill(segundoDeCadaCasilla, Long.MIN_VALUE);
    }

    synchronized void registrar(Instant ahora) {
        long segundo = ahora.getEpochSecond();
        int casilla = (int) Math.floorMod(segundo, (long) segundos);
        if (segundoDeCadaCasilla[casilla] != segundo) {
            segundoDeCadaCasilla[casilla] = segundo;
            conteos[casilla] = 0;
        }
        conteos[casilla]++;
    }

    /** Eventos registrados en los últimos N segundos (incluido el segundo en curso). */
    synchronized long total(Instant ahora) {
        long actual = ahora.getEpochSecond();
        long suma = 0;
        for (int i = 0; i < segundos; i++) {
            long edad = actual - segundoDeCadaCasilla[i];
            if (edad >= 0 && edad < segundos) {
                suma += conteos[i];
            }
        }
        return suma;
    }
}
