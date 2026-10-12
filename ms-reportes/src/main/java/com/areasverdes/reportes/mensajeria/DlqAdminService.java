package com.areasverdes.reportes.mensajeria;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.GetResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.areasverdes.reportes.config.RabbitNames.MANTENIMIENTO_DLQ;

/**
 * Administración de la dead letter queue: contar, inspeccionar sin consumir, reprocesar y purgar.
 *
 * Usa el AmqpAdmin de Spring Boot (implementado por RabbitAdmin) para contar y purgar.
 * Trabaja a nivel de canal AMQP (basicGet/basicAck/basicNack) porque necesita leer los
 * headers crudos (x-death) y controlar exactamente cuándo se confirma cada mensaje.
 */
@Service
public class DlqAdminService {

    private static final Logger log = LoggerFactory.getLogger(DlqAdminService.class);

    /** Tope de mensajes por operación, para no traer la DLQ entera a memoria. */
    public static final int LIMITE_MAXIMO = 500;
    /** Header propio que cuenta cuántas veces se reprocesó un mensaje desde la DLQ. */
    public static final String HEADER_REPROCESOS = "x-dlq-reprocesos";

    private static final long TIMEOUT_CONFIRMACION_MS = 5_000;
    /** Exchange por defecto de RabbitMQ: enruta directo a la cola cuyo nombre es la routing key. */
    private static final String EXCHANGE_POR_DEFECTO = "";

    private final RabbitTemplate rabbitTemplate;
    private final AmqpAdmin rabbitAdmin;
    private final ObjectMapper objectMapper;
    /** Compartido con MensajeriaMonitor: ningún conteo mientras haya mensajes fuera de la cola. */
    private final DlqLock dlqLock;

    public DlqAdminService(RabbitTemplate rabbitTemplate, AmqpAdmin rabbitAdmin, ObjectMapper objectMapper,
                           DlqLock dlqLock) {
        this.rabbitTemplate = rabbitTemplate;
        this.rabbitAdmin = rabbitAdmin;
        this.objectMapper = objectMapper;
        this.dlqLock = dlqLock;
    }

    /** Cantidad de mensajes listos en la DLQ (0 si la cola aún no existe). */
    public long contar() {
        long cantidad = dlqLock.conLock(() -> {
            QueueInformation info = rabbitAdmin.getQueueInfo(MANTENIMIENTO_DLQ);
            return info == null ? 0L : (long) info.getMessageCount();
        });
        // DEBUG: lo consultan el panel (cada 5 s con auto-actualizar) y otros flujos de lectura.
        log.debug("[DLQ] Consulta de cantidad: {} mensaje(s) en {}", cantidad, MANTENIMIENTO_DLQ);
        return cantidad;
    }

    /**
     * Lista hasta {@code limit} mensajes SIN consumirlos: los toma con basicGet sin ack y, al
     * terminar, los devuelve todos con basicNack(requeue=true) en el mismo canal.
     */
    public List<MensajeDlq> listar(int limit) {
        int maximo = acotar(limit);
        List<MensajeDlq> mensajes = dlqLock.conLock(() -> rabbitTemplate.execute(channel -> {
            List<Long> tomados = new ArrayList<>();
            List<MensajeDlq> leidos = new ArrayList<>();
            try {
                while (leidos.size() < maximo) {
                    GetResponse respuesta = channel.basicGet(MANTENIMIENTO_DLQ, false);
                    if (respuesta == null) {
                        break;
                    }
                    tomados.add(respuesta.getEnvelope().getDeliveryTag());
                    leidos.add(convertir(respuesta));
                }
            } finally {
                devolver(channel, tomados);
            }
            return leidos;
        }));
        List<MensajeDlq> resultado = mensajes == null ? List.of() : mensajes;
        log.debug("[DLQ] Inspección: {} mensaje(s) leído(s) sin consumir (límite {})", resultado.size(), maximo);
        return resultado;
    }

    /**
     * Republica hasta {@code limit} mensajes SOLO en la cola donde murieron (campo "queue" de x-death),
     * usando el exchange por defecto ("") con routing key = nombre de esa cola. Así el mensaje no vuelve
     * a pasar por el exchange de mantenimientos y no se duplica en las otras colas enlazadas (p. ej. la
     * de notificaciones). Se conservan body y contentType.
     *
     * Cada mensaje se confirma (ack) en la DLQ solo después de que el broker confirmó la publicación
     * (publisher confirms). Si la cola destino no existe (el exchange por defecto descartaría el mensaje
     * en silencio) o la publicación falla, el mensaje se devuelve a la DLQ.
     */
    public ResultadoReproceso reprocesar(int limit) {
        int maximo = acotar(limit);
        ResultadoReproceso resultado = dlqLock.conLock(() -> rabbitTemplate.execute(channel -> {
            channel.confirmSelect();
            List<Long> aDevolver = new ArrayList<>();
            int reprocesados = 0;
            try {
                for (int i = 0; i < maximo; i++) {
                    GetResponse respuesta = channel.basicGet(MANTENIMIENTO_DLQ, false);
                    if (respuesta == null) {
                        break;
                    }
                    long tag = respuesta.getEnvelope().getDeliveryTag();
                    MensajeDlq mensaje = convertir(respuesta);

                    String colaDestino = mensaje.xDeath().isEmpty() ? null : mensaje.xDeath().get(0).queue();
                    if (colaDestino == null) {
                        log.warn("[DLQ] Mensaje {} sin x-death utilizable: se deja en la DLQ", describir(mensaje, tag));
                        aDevolver.add(tag);
                        continue;
                    }
                    if (rabbitAdmin.getQueueInfo(colaDestino) == null) {
                        log.warn("[DLQ] La cola destino '{}' de {} no existe: se deja en la DLQ", colaDestino, describir(mensaje, tag));
                        aDevolver.add(tag);
                        continue;
                    }
                    try {
                        channel.basicPublish(EXCHANGE_POR_DEFECTO, colaDestino,
                                propiedadesParaReprocesar(respuesta.getProps()), respuesta.getBody());
                        channel.waitForConfirmsOrDie(TIMEOUT_CONFIRMACION_MS);
                    } catch (Exception e) {
                        aDevolver.add(tag);
                        log.error("[DLQ] Falló la republicación de {} hacia la cola '{}': {}. Se detiene el reproceso.",
                                describir(mensaje, tag), colaDestino, e.getMessage());
                        break;
                    }
                    channel.basicAck(tag, false);
                    reprocesados++;
                    log.info("[DLQ] Reprocesado {} → cola '{}' (exchange por defecto; routing key original '{}')",
                            describir(mensaje, tag), colaDestino, mensaje.routingKeyOriginal());
                }
            } finally {
                devolver(channel, aDevolver);
            }
            return new ResultadoReproceso(reprocesados, aDevolver.size());
        }));
        ResultadoReproceso r = resultado == null ? new ResultadoReproceso(0, 0) : resultado;
        log.info("[DLQ] Reproceso terminado: {} reprocesado(s), {} devuelto(s) a la DLQ", r.reprocesados(), r.omitidos());
        return r;
    }

    /** Elimina todos los mensajes listos de la DLQ. */
    public int purgar() {
        int eliminados = dlqLock.conLock(() -> rabbitAdmin.purgeQueue(MANTENIMIENTO_DLQ));
        log.warn("[DLQ] Purga: {} mensaje(s) eliminado(s) de {}", eliminados, MANTENIMIENTO_DLQ);
        return eliminados;
    }

    // ------------------------------------------------------------------ helpers

    /** messageId si lo hay (ms-areas no lo setea); si no, el delivery tag para identificarlo en el log. */
    private static String describir(MensajeDlq mensaje, long tag) {
        return mensaje.messageId() != null ? mensaje.messageId() : "(tag " + tag + ")";
    }

    private static int acotar(int limit) {
        return Math.max(1, Math.min(limit, LIMITE_MAXIMO));
    }

    /** basicNack(requeue=true) de cada mensaje tomado. Si el canal ya se cerró, el broker los reencola solo. */
    private static void devolver(Channel channel, List<Long> tags) {
        for (long tag : tags) {
            try {
                channel.basicNack(tag, false, true);
            } catch (Exception e) {
                log.warn("[DLQ] No se pudo devolver el mensaje (tag {}) a la DLQ: {}", tag, e.getMessage());
            }
        }
    }

    MensajeDlq convertir(GetResponse respuesta) {
        AMQP.BasicProperties props = respuesta.getProps();
        Map<String, Object> headers = props.getHeaders() == null ? Map.of() : props.getHeaders();
        List<RegistroMuerte> xDeath = leerXDeath(headers.get("x-death"));

        String exchangeOriginal = null;
        String routingKeyOriginal = null;
        if (!xDeath.isEmpty()) {
            RegistroMuerte ultima = xDeath.get(0);
            exchangeOriginal = ultima.exchange();
            routingKeyOriginal = ultima.routingKeys().isEmpty() ? null : ultima.routingKeys().get(0);
        }
        return new MensajeDlq(props.getMessageId(), props.getContentType(),
                leerBody(respuesta.getBody(), props.getContentType()),
                exchangeOriginal, routingKeyOriginal, xDeath);
    }

    private Object leerBody(byte[] body, String contentType) {
        String texto = new String(body, StandardCharsets.UTF_8);
        String recortado = texto.stripLeading();
        boolean pareceJson = (contentType != null && contentType.contains("json"))
                || recortado.startsWith("{") || recortado.startsWith("[");
        if (pareceJson) {
            try {
                return objectMapper.readTree(body);
            } catch (Exception ignored) {
                // No era JSON válido: se devuelve como texto.
            }
        }
        return texto;
    }

    @SuppressWarnings("unchecked")
    private static List<RegistroMuerte> leerXDeath(Object valor) {
        if (!(valor instanceof List<?> entradas)) {
            return List.of();
        }
        List<RegistroMuerte> registros = new ArrayList<>();
        for (Object entrada : entradas) {
            if (!(entrada instanceof Map<?, ?> mapa)) {
                continue;
            }
            Map<String, Object> m = (Map<String, Object>) mapa;
            List<String> routingKeys = new ArrayList<>();
            if (m.get("routing-keys") instanceof List<?> keys) {
                keys.forEach(k -> routingKeys.add(String.valueOf(k)));
            }
            registros.add(new RegistroMuerte(
                    texto(m.get("queue")),
                    texto(m.get("reason")),
                    m.get("count") instanceof Number n ? n.longValue() : 0,
                    m.get("time") instanceof Date d ? d.toInstant() : null,
                    texto(m.get("exchange")),
                    List.copyOf(routingKeys)));
        }
        return registros;
    }

    private static String texto(Object valor) {
        return valor == null ? null : valor.toString(); // LongString → String
    }

    /**
     * Copia las propiedades originales (contentType, messageId, persistencia...) sin los headers
     * de dead-lettering, y suma 1 al contador propio de reprocesos para dejar trazabilidad.
     */
    private static AMQP.BasicProperties propiedadesParaReprocesar(AMQP.BasicProperties original) {
        Map<String, Object> headers = new HashMap<>();
        if (original.getHeaders() != null) {
            original.getHeaders().forEach((clave, valor) -> {
                if (!clave.equals("x-death") && !clave.startsWith("x-first-death") && !clave.startsWith("x-last-death")) {
                    headers.put(clave, valor);
                }
            });
        }
        long reprocesosPrevios = headers.get(HEADER_REPROCESOS) instanceof Number n ? n.longValue() : 0;
        headers.put(HEADER_REPROCESOS, reprocesosPrevios + 1);

        return original.builder()
                .headers(headers)
                .timestamp(original.getTimestamp() != null ? original.getTimestamp() : Date.from(Instant.now()))
                .build();
    }
}
