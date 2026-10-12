package com.areasverdes.areas.rpc;

import com.areasverdes.areas.config.RabbitNames;
import com.areasverdes.areas.entity.AreaVerde;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;

/**
 * Servidor RPC (Request/Reply): ms-reportes pregunta por un área antes de crear un reporte.
 *
 * El valor RETORNADO es la respuesta: Spring AMQP la publica en la cola del header replyTo del
 * mensaje (direct reply-to del cliente) con el mismo correlationId. No hay JWT: es tráfico interno.
 *
 * Nunca lanza excepciones hacia el broker: un área inexistente o un error se RESPONDEN.
 */
@Component
public class ConsultaAreaRpcServer {

    private static final Logger log = LoggerFactory.getLogger(ConsultaAreaRpcServer.class);

    private final AreaVerdeRepository areaVerdeRepository;

    public ConsultaAreaRpcServer(AreaVerdeRepository areaVerdeRepository) {
        this.areaVerdeRepository = areaVerdeRepository;
    }

    @RabbitListener(queues = RabbitNames.AREAS_CONSULTA_QUEUE)
    public ConsultaAreaResponse consultar(ConsultaAreaRequest request,
                                          @Header(name = AmqpHeaders.CORRELATION_ID, required = false) String correlationId) {
        Long id = request == null ? null : request.areaVerdeId();
        ConsultaAreaResponse respuesta = responder(id);
        log.info("[RPC] {} respondió área #{} (existe={}, disponible={}) correlationId={}",
                RabbitNames.AREAS_CONSULTA_QUEUE, id, respuesta.existe(), respuesta.disponibleParaReportes(), correlationId);
        return respuesta;
    }

    private ConsultaAreaResponse responder(Long areaVerdeId) {
        if (areaVerdeId == null) {
            return ConsultaAreaResponse.error(null, "Solicitud sin areaVerdeId");
        }
        try {
            return areaVerdeRepository.findById(areaVerdeId)
                    .map(ConsultaAreaRpcServer::disponibilidad)
                    .orElseGet(() -> ConsultaAreaResponse.inexistente(areaVerdeId));
        } catch (RuntimeException e) {
            log.error("[RPC] Error consultando área #{}: {}", areaVerdeId, e.getMessage());
            return ConsultaAreaResponse.error(areaVerdeId, "Error interno al consultar el área: " + e.getMessage());
        }
    }

    /**
     * MISMA regla que la validación HTTP (AreasClient → GET /api/areas-verdes/{id}): ese endpoint
     * devuelve el área en cualquier estado, así que hoy solo se rechaza un área INEXISTENTE. Un área
     * INACTIVA o EN_MANTENIMIENTO sigue aceptando reportes. Si se endurece la regla, va acá.
     */
    private static ConsultaAreaResponse disponibilidad(AreaVerde area) {
        return new ConsultaAreaResponse(area.getId(), true, area.getNombre(), area.getEstado().name(),
                true, false, null);
    }
}
