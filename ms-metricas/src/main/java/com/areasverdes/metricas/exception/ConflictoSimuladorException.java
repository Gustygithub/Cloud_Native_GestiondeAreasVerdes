package com.areasverdes.metricas.exception;

/** El simulador ya está corriendo y no se puede iniciar otra corrida (409). */
public class ConflictoSimuladorException extends RuntimeException {

    public ConflictoSimuladorException(String mensaje) {
        super(mensaje);
    }
}
