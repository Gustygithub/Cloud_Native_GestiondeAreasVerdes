package com.areasverdes.reportes.outbox;

import java.util.List;
import java.util.Map;

/**
 * @param conteo              eventos por estado (PENDIENTE, ENVIADO, FALLIDO)
 * @param pendientesAntiguos  PENDIENTE con más de 1 minuto (genera alerta)
 * @param pendientesYFallidos hasta 50, del más viejo al más nuevo
 * @param ultimos             los 20 eventos más recientes, en cualquier estado
 * @param ultimosEnviados     los 5 ENVIADO más recientes por hora de envío (aunque haya muchos pendientes)
 */
public record OutboxResumen(
        String servicio,
        Map<String, Long> conteo,
        long pendientesAntiguos,
        List<OutboxEventoDto> pendientesYFallidos,
        List<OutboxEventoDto> ultimos,
        List<OutboxEventoDto> ultimosEnviados) {
}
