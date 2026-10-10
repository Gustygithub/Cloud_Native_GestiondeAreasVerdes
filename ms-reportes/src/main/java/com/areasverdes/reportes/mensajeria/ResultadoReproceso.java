package com.areasverdes.reportes.mensajeria;

/**
 * @param reprocesados mensajes republicados en la cola donde murieron y eliminados de la DLQ
 * @param omitidos     mensajes devueltos a la DLQ (sin x-death, cola destino inexistente o error al publicar)
 */
public record ResultadoReproceso(int reprocesados, int omitidos) {
}
