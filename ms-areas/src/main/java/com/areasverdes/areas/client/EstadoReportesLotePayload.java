package com.areasverdes.areas.client;

import java.util.List;

/** Cuerpo que ms-areas envía a ms-reportes para cambiar el estado de un lote de reportes. */
public record EstadoReportesLotePayload(List<Long> reporteIds, String estado, Long mantenimientoId) {
}
