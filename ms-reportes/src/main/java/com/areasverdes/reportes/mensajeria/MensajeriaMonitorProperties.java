package com.areasverdes.reportes.mensajeria;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Umbrales del monitor de mensajería (prefijo {@code mensajeria.monitor} en application.yml).
 *
 * @param habilitado        si false, no se programa la revisión periódica (el endpoint de estado sigue funcionando)
 * @param intervaloMs       cada cuánto se revisan las colas
 * @param umbralDlq         alerta si la DLQ tiene MÁS de estos mensajes
 * @param umbralAcumulacion alerta si una cola de trabajo tiene MÁS de estos mensajes
 * @param minConsumidores   alerta si una cola de trabajo tiene MENOS consumidores que esto
 * @param colasTrabajo      colas de trabajo que se vigilan (la DLQ se vigila siempre)
 */
@ConfigurationProperties(prefix = "mensajeria.monitor")
public record MensajeriaMonitorProperties(
        @DefaultValue("true") boolean habilitado,
        @DefaultValue("30000") long intervaloMs,
        @DefaultValue("0") long umbralDlq,
        @DefaultValue("100") long umbralAcumulacion,
        @DefaultValue("1") int minConsumidores,
        @DefaultValue({"reportes.mantenimiento.queue", "notificaciones.completado.queue"}) List<String> colasTrabajo) {
}
