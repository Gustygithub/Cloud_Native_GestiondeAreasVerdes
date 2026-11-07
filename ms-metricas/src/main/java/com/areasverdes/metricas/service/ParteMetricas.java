package com.areasverdes.metricas.service;

import com.areasverdes.metricas.config.KafkaTopicos;

/**
 * Las métricas de un área tienen dos partes que vienen de tópicos distintos: los reportes
 * ({@code areasverdes.reportes.eventos}, 6 particiones) y los mantenimientos
 * ({@code areasverdes.mantenimientos.eventos}, 3 particiones). Como el reparto de particiones de los dos
 * tópicos en el grupo es independiente, cada parte de un área puede tenerla una instancia distinta:
 * cada instancia es la ÚNICA autoridad sobre la parte cuya partición tiene asignada.
 */
public enum ParteMetricas {

    REPORTES(KafkaTopicos.REPORTES_EVENTOS, KafkaTopicos.PARTICIONES_REPORTES),
    MANTENIMIENTOS(KafkaTopicos.MANTENIMIENTOS_EVENTOS, KafkaTopicos.PARTICIONES_MANTENIMIENTOS);

    private final String topico;
    private final int particiones;

    ParteMetricas(String topico, int particiones) {
        this.topico = topico;
        this.particiones = particiones;
    }

    public String topico() {
        return topico;
    }

    public int particiones() {
        return particiones;
    }

    /** Parte que corresponde a un tópico de eventos, o null si el tópico no es de eventos. */
    public static ParteMetricas deTopico(String topico) {
        for (ParteMetricas parte : values()) {
            if (parte.topico.equals(topico)) {
                return parte;
            }
        }
        return null;
    }
}
