package com.areasverdes.reportes.mensajeria;

import org.springframework.stereotype.Component;

import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/**
 * Serializa todo acceso a la DLQ dentro de esta instancia de ms-reportes.
 *
 * Inspeccionar y reprocesar sacan mensajes de la cola con basicGet (quedan "unacked") y los
 * devuelven o confirman al final. Mientras tanto, getQueueInfo solo cuenta los mensajes "ready",
 * así que un conteo concurrente vería la DLQ vacía aunque no lo esté (y el monitor registraría un
 * falso [RECUPERADO]). Con este lock compartido, ningún conteo ocurre mientras hay mensajes
 * momentáneamente fuera de la cola.
 *
 * Alcance: es un lock en memoria; protege una sola instancia del servicio.
 */
@Component
public class DlqLock {

    private final ReentrantLock lock = new ReentrantLock();

    public <T> T conLock(Supplier<T> accion) {
        lock.lock();
        try {
            return accion.get();
        } finally {
            lock.unlock();
        }
    }

    /** Para tests: indica si alguna operación sobre la DLQ está en curso. */
    public boolean estaTomado() {
        return lock.isLocked();
    }
}
