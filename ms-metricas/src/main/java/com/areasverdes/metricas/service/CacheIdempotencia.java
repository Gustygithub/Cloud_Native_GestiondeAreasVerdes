package com.areasverdes.metricas.service;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Caché LRU acotado de eventId ya procesados. Kafka entrega "al menos una vez" (un rebalanceo o un
 * reintento puede re-entregar un mensaje), así que se descartan los eventId repetidos. Al llenarse
 * se olvida el menos usado recientemente: la memoria queda acotada aunque el flujo no termine.
 */
class CacheIdempotencia {

    private final Map<String, Boolean> vistos;

    CacheIdempotencia(int capacidad) {
        this.vistos = new LinkedHashMap<>(capacidad * 4 / 3 + 1, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> masAntiguo) {
                return size() > capacidad;
            }
        };
    }

    /**
     * Se llama DESPUÉS de aplicar el evento con éxito (si falla, no queda registrado y el reintento lo procesa).
     *
     * @return true si el eventId es nuevo (y queda registrado); false si ya se había visto.
     */
    synchronized boolean registrar(String eventId) {
        if (vistos.get(eventId) != null) {
            return false;
        }
        vistos.put(eventId, Boolean.TRUE);
        return true;
    }

    /** @return true si el eventId ya se procesó (no lo registra). */
    synchronized boolean contiene(String eventId) {
        return vistos.get(eventId) != null;
    }

    synchronized int tamano() {
        return vistos.size();
    }
}
