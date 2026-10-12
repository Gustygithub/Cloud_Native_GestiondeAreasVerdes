package com.areasverdes.reportes.mensajeria;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Interruptor en memoria para DEMOSTRAR una falla transitoria del consumidor (solo perfil
 * "local"; en prod este bean no existe). Mientras está activo, el listener de
 * reportes.mantenimiento.queue falla antes de procesar → 3 reintentos → DLQ.
 */
@Component
@Profile("local")
public class SimuladorFalla {

    public static final String MENSAJE = "Falla simulada: base de datos no disponible";

    private final AtomicBoolean activo = new AtomicBoolean(false);

    public boolean isActivo() {
        return activo.get();
    }

    public void setActivo(boolean valor) {
        activo.set(valor);
    }

    /** Lanza la falla si el interruptor está activo. */
    public void fallarSiEstaActivo() {
        if (activo.get()) {
            throw new FallaSimuladaException(MENSAJE);
        }
    }

    public static class FallaSimuladaException extends RuntimeException {
        public FallaSimuladaException(String mensaje) {
            super(mensaje);
        }
    }
}
