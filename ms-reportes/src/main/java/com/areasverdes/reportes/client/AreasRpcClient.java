package com.areasverdes.reportes.client;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.rpc.AreaNoDisponibleException;
import com.areasverdes.reportes.rpc.ConsultaAreaRequest;
import com.areasverdes.reportes.rpc.ConsultaAreaResponse;
import jakarta.persistence.EntityNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.UUID;

/**
 * Cliente RPC (Request/Reply) hacia ms-areas sobre RabbitMQ. Envía ConsultaAreaRequest a
 * "areas.rpc.exchange" / "area.consultar" y ESPERA la respuesta (bloqueante) usando direct reply-to,
 * el mecanismo por defecto de Spring AMQP: el broker entrega la respuesta directo a este canal, sin
 * crear una cola de respuesta.
 *
 * Contrato de errores, igual que el cliente HTTP (AreasClient):
 *  - área inexistente → EntityNotFoundException (404)
 *  - timeout, broker caído o error interno de ms-areas → ServicioNoDisponibleException (503)
 */
@Component
public class AreasRpcClient implements ValidadorArea {

    private static final Logger log = LoggerFactory.getLogger(AreasRpcClient.class);
    private static final ParameterizedTypeReference<ConsultaAreaResponse> TIPO_RESPUESTA =
            new ParameterizedTypeReference<>() {
            };

    private final RabbitTemplate rabbitTemplate;
    /** Mismo valor que usa RabbitTemplate como reply-timeout (spring.rabbitmq.template.reply-timeout). */
    private final long timeoutMs;

    public AreasRpcClient(RabbitTemplate rabbitTemplate,
                          @Value("${spring.rabbitmq.template.reply-timeout:3000ms}") Duration replyTimeout) {
        this.rabbitTemplate = rabbitTemplate;
        this.timeoutMs = replyTimeout.toMillis();
    }

    @Override
    public AreaVerdeDto obtenerArea(Long areaVerdeId) {
        String correlationId = UUID.randomUUID().toString();
        long inicio = System.nanoTime();
        ConsultaAreaResponse respuesta;
        try {
            respuesta = rabbitTemplate.convertSendAndReceiveAsType(
                    RabbitNames.AREAS_RPC_EXCHANGE, RabbitNames.RK_AREA_CONSULTAR,
                    new ConsultaAreaRequest(areaVerdeId),
                    mensaje -> {
                        mensaje.getMessageProperties().setCorrelationId(correlationId);
                        // Si nadie la consume antes del timeout, el broker la descarta: ms-areas no procesa
                        // consultas que el cliente ya abandonó.
                        mensaje.getMessageProperties().setExpiration(String.valueOf(timeoutMs));
                        return mensaje;
                    },
                    TIPO_RESPUESTA);
        } catch (AmqpException e) {
            log.error("[RPC] Error de mensajería consultando área #{}: {}", areaVerdeId, e.getMessage());
            throw new ServicioNoDisponibleException(
                    "El servicio de áreas verdes no está disponible en este momento. Intenta nuevamente.");
        }
        long ms = (System.nanoTime() - inicio) / 1_000_000;

        if (respuesta == null) {
            log.warn("[RPC] Timeout consultando área #{} tras {} ms", areaVerdeId, timeoutMs);
            throw new ServicioNoDisponibleException(
                    "El servicio de áreas verdes no respondió a tiempo. Intenta nuevamente.");
        }
        log.info("[RPC] Consulta área #{} → respuesta en {} ms (correlationId {})", areaVerdeId, ms, correlationId);

        if (respuesta.errorInterno()) {
            throw new ServicioNoDisponibleException(
                    "El servicio de áreas verdes no pudo validar el área en este momento. Intenta nuevamente.");
        }
        if (!respuesta.existe()) {
            throw new EntityNotFoundException("Área verde no encontrada: " + areaVerdeId);
        }
        if (!respuesta.disponibleParaReportes()) {
            throw new AreaNoDisponibleException(respuesta.motivo() != null ? respuesta.motivo()
                    : "El área verde #" + areaVerdeId + " no admite reportes");
        }
        // Mismo DTO que devuelve el cliente HTTP; ReporteService usa id y nombre.
        return new AreaVerdeDto(respuesta.areaVerdeId(), respuesta.nombre(), null, null, respuesta.estado());
    }
}
