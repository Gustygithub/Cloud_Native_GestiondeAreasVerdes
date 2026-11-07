package com.areasverdes.metricas.service;

/**
 * Indica si ESTA instancia es dueña de cada parte de las métricas de un área, es decir, si tiene
 * asignada la partición donde caen los eventos de esa área (key = areaVerdeId) en el tópico de la parte.
 * Solo el dueño de una parte la publica en el snapshot; la otra parte se toma del último snapshot del
 * tópico compactado.
 */
public interface PropiedadAreas {

    /** Sin Kafka (app.kafka.habilitado=false) o en pruebas: una sola instancia, dueña de todo. */
    PropiedadAreas TODAS = (parte, areaVerdeId) -> true;

    boolean esDueno(ParteMetricas parte, Long areaVerdeId);
}
