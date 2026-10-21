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
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.areasverdes.reportes.config.RabbitNames.dlqDe;

/**
 * Administración de las dead letter queues (una por cola de trabajo, "&lt;cola&gt;.dlq"): contar,
 * inspeccionar sin consumir, reprocesar y purgar.
 *
 * Todas las operaciones aceptan una DLQ concreta (parámetro {@code cola}: el nombre de la DLQ o el de su
 * cola de origen) o, sin parámetro, actúan sobre TODAS las DLQ configuradas en {@code mensajeria.dlq.colas}.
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
    private final List<String> dlqs;

    public DlqAdminService(RabbitTemplate rabbitTemplate, AmqpAdmin rabbitAdmin, ObjectMapper objectMapper,
                           DlqLock dlqLock, DlqProperties dlqProperties) {
        this.rabbitTemplate = rabbitTemplate;
        this.rabbitAdmin = rabbitAdmin;
        this.objectMapper = objectMapper;
        this.dlqLock = dlqLock;
        this.dlqs = dlqProperties.colas();
    }

    /** Las DLQ que se administran (mensajeria.dlq.colas). */
    public List<String> colas() {
        return dlqs;
    }

    /**
     * Qué DLQ abarca una operación: todas si {@code cola} viene vacío; si no, esa. Acepta el nombre de la
     * DLQ ("reportes.mantenimiento.queue.dlq") o el de su cola de origen ("reportes.mantenimiento.queue").
     *
     * @throws DlqNoEncontradaException si no es ninguna de las DLQ configuradas
     */
    public List<String> resolver(String cola) {
        if (!StringUtils.hasText(cola)) {
            return dlqs;
        }
        String buscada = cola.trim();
        if (dlqs.contains(buscada)) {
            return List.of(buscada);
        }
        if (dlqs.contains(dlqDe(buscada))) {
            return List.of(dlqDe(buscada));
        }
        throw new DlqNoEncontradaException(buscada, dlqs);
    }

    /** Mensajes listos en cada DLQ (0 si la cola aún no existe), en el orden configurado. */
    public Map<String, Long> contarPorDlq(String cola) {
        List<String> objetivo = resolver(cola);
        Map<String, Long> porDlq = dlqLock.conLock(() -> {
            Map<String, Long> conteos = new LinkedHashMap<>();
            for (String dlq : objetivo) {
                QueueInformation info = rabbitAdmin.getQueueInfo(dlq);
                conteos.put(dlq, info == null ? 0L : (long) info.getMessageCount());
            }
            return conteos;
        });
        // DEBUG: lo consultan el panel (cada 5 s con auto-actualizar) y otros flujos de lectura.
        log.debug("[DLQ] Consulta de cantidad: {} mensaje(s) en {}", total(porDlq), describir(objetivo));
        return porDlq;
    }

    /** Total de mensajes listos en las DLQ abarcadas. */
    public long contar(String cola) {
        return total(contarPorDlq(cola));
    }

    /** Total de mensajes listos en todas las DLQ. */
    public long contar() {
        return contar(null);
    }

    public List<MensajeDlq> listar(int limit) {
        return listar(limit, null);
    }

    /**
     * Lista hasta {@code limit} mensajes (en total, recorriendo las DLQ en orden) SIN consumirlos: los toma
     * con basicGet sin ack y, al terminar cada DLQ, los devuelve todos con basicNack(requeue=true) en el
     * mismo canal.
     */
    public List<MensajeDlq> listar(int limit, String cola) {
        int maximo = acotar(limit);
        List<String> objetivo = resolver(cola);
        List<MensajeDlq> resultado = dlqLock.conLock(() -> {
            List<MensajeDlq> acumulados = new ArrayList<>();
            for (String dlq : objetivo) {
                int restantes = maximo - acumulados.size();
                if (restantes <= 0) {
                    break;
                }
                acumulados.addAll(listarDe(dlq, restantes));
            }
            return acumulados;
        });
        log.debug("[DLQ] Inspección: {} mensaje(s) leído(s) sin consumir (límite {}) en {}",
                resultado.size(), maximo, describir(objetivo));
        return resultado;
    }

    public ResultadoReproceso reprocesar(int limit) {
        return reprocesar(limit, null);
    }

    /**
     * Republica hasta {@code limit} mensajes (en total) SOLO en la cola donde murieron (campo "queue" de
     * x-death), usando el exchange por defecto ("") con routing key = nombre de esa cola. Así el mensaje no
     * vuelve a pasar por el exchange de mantenimientos y no se duplica en las otras colas enlazadas (p. ej. la
     * de notificaciones). Se conservan body y contentType.
     *
     * Cada mensaje se confirma (ack) en su DLQ solo después de que el broker confirmó la publicación
     * (publisher confirms). Si la cola destino no existe (el exchange por defecto descartaría el mensaje
     * en silencio) o la publicación falla, el mensaje se devuelve a la DLQ.
     */
    public ResultadoReproceso reprocesar(int limit, String cola) {
        int maximo = acotar(limit);
        List<String> objetivo = resolver(cola);
        ResultadoReproceso r = dlqLock.conLock(() -> {
            int reprocesados = 0;
            int omitidos = 0;
            for (String dlq : objetivo) {
                int restantes = maximo - reprocesados - omitidos;
                if (restantes <= 0) {
                    break;
                }
                ResultadoReproceso parcial = reprocesarDe(dlq, restantes);
                reprocesados += parcial.reprocesados();
                omitidos += parcial.omitidos();
            }
            return new ResultadoReproceso(reprocesados, omitidos);
        });
        log.info("[DLQ] Reproceso terminado: {} reprocesado(s), {} devuelto(s) a la DLQ ({})",
                r.reprocesados(), r.omitidos(), describir(objetivo));
        return r;
    }

    public int purgar() {
        return purgar(null);
    }

    /** Elimina todos los mensajes listos de las DLQ abarcadas. */
    public int purgar(String cola) {
        List<String> objetivo = resolver(cola);
        Map<String, Integer> eliminadosPorDlq = dlqLock.conLock(() -> {
            Map<String, Integer> eliminados = new LinkedHashMap<>();
            for (String dlq : objetivo) {
                eliminados.put(dlq, siExiste(dlq, () -> rabbitAdmin.purgeQueue(dlq), 0));
            }
            return eliminados;
        });
        int total = eliminadosPorDlq.values().stream().mapToInt(Integer::intValue).sum();
        log.warn("[DLQ] Purga: {} mensaje(s) eliminado(s) de {} {}", total, describir(objetivo), eliminadosPorDlq);
        return total;
    }

    // ------------------------------------------------------------------ por DLQ

    /**
     * Ejecuta una operación sobre una DLQ y, si el broker responde 404 (la cola todavía no existe: por ejemplo
     * areas.reportes.queue.dlq mientras ms-areas no arrancó), la trata como vacía en vez de fallar. Cualquier otro
     * error (broker caído, etc.) se propaga.
     */
    private <T> T siExiste(String dlq, java.util.function.Supplier<T> operacion, T valorSiNoExiste) {
        try {
            return operacion.get();
        } catch (org.springframework.amqp.AmqpException e) {
            if (esColaInexistente(e)) {
                log.debug("[DLQ] La cola {} todavía no existe en el broker: se trata como vacía", dlq);
                return valorSiNoExiste;
            }
            throw e;
        }
    }

    /** El motivo de un error de canal viaja como causa: AmqpIOException → IOException → ShutdownSignalException(Channel.Close). */
    static boolean esColaInexistente(Throwable error) {
        for (Throwable actual = error; actual != null; actual = actual.getCause() == actual ? null : actual.getCause()) {
            if (actual instanceof com.rabbitmq.client.ShutdownSignalException senal
                    && senal.getReason() instanceof AMQP.Channel.Close cierre) {
                return cierre.getReplyCode() == 404;
            }
        }
        return false;
    }

    /** Lee sin consumir hasta {@code maximo} mensajes de UNA DLQ. Se llama con el lock tomado. */
    private List<MensajeDlq> listarDe(String dlq, int maximo) {
        return siExiste(dlq, () -> listarExistente(dlq, maximo), List.of());
    }

    private List<MensajeDlq> listarExistente(String dlq, int maximo) {
        List<MensajeDlq> leidos = rabbitTemplate.execute(channel -> {
            List<Long> tomados = new ArrayList<>();
            List<MensajeDlq> mensajes = new ArrayList<>();
            try {
                while (mensajes.size() < maximo) {
                    GetResponse respuesta = channel.basicGet(dlq, false);
                    if (respuesta == null) {
                        break;
                    }
                    tomados.add(respuesta.getEnvelope().getDeliveryTag());
                    mensajes.add(convertir(respuesta));
                }
            } finally {
                devolver(channel, tomados);
            }
            return mensajes;
        });
        return leidos == null ? List.of() : leidos;
    }

    /** Reprocesa hasta {@code maximo} mensajes de UNA DLQ. Se llama con el lock tomado. */
    private ResultadoReproceso reprocesarDe(String dlq, int maximo) {
        return siExiste(dlq, () -> reprocesarExistente(dlq, maximo), new ResultadoReproceso(0, 0));
    }

    private ResultadoReproceso reprocesarExistente(String dlq, int maximo) {
        ResultadoReproceso resultado = rabbitTemplate.execute(channel -> {
            channel.confirmSelect();
            List<Long> aDevolver = new ArrayList<>();
            int reprocesados = 0;
            try {
                for (int i = 0; i < maximo; i++) {
                    GetResponse respuesta = channel.basicGet(dlq, false);
                    if (respuesta == null) {
                        break;
                    }
                    long tag = respuesta.getEnvelope().getDeliveryTag();
                    MensajeDlq mensaje = convertir(respuesta);

                    String colaDestino = mensaje.xDeath().isEmpty() ? null : mensaje.xDeath().get(0).queue();
                    if (colaDestino == null) {
                        log.warn("[DLQ] Mensaje {} sin x-death utilizable: se deja en {}", describir(mensaje, tag), dlq);
                        aDevolver.add(tag);
                        continue;
                    }
                    if (rabbitAdmin.getQueueInfo(colaDestino) == null) {
                        log.warn("[DLQ] La cola destino '{}' de {} no existe: se deja en {}", colaDestino, describir(mensaje, tag), dlq);
                        aDevolver.add(tag);
                        continue;
                    }
                    try {
                        channel.basicPublish(EXCHANGE_POR_DEFECTO, colaDestino,
                                propiedadesParaReprocesar(respuesta.getProps()), respuesta.getBody());
                        channel.waitForConfirmsOrDie(TIMEOUT_CONFIRMACION_MS);
                    } catch (Exception e) {
                        aDevolver.add(tag);
                        log.error("[DLQ] Falló la republicación de {} hacia la cola '{}': {}. Se detiene el reproceso de {}.",
                                describir(mensaje, tag), colaDestino, e.getMessage(), dlq);
                        break;
                    }
                    channel.basicAck(tag, false);
                    reprocesados++;
                    log.info("[DLQ] Reprocesado {} de {} → cola '{}' (exchange por defecto; routing key original '{}')",
                            describir(mensaje, tag), dlq, colaDestino, mensaje.routingKeyOriginal());
                }
            } finally {
                devolver(channel, aDevolver);
            }
            return new ResultadoReproceso(reprocesados, aDevolver.size());
        });
        return resultado == null ? new ResultadoReproceso(0, 0) : resultado;
    }

    // ------------------------------------------------------------------ helpers

    private static long total(Map<String, Long> porDlq) {
        return porDlq.values().stream().mapToLong(Long::longValue).sum();
    }

    /** Para los logs: el nombre de la DLQ, o "todas las DLQ" si son varias. */
    private String describir(List<String> objetivo) {
        return objetivo.size() == 1 ? objetivo.get(0) : "todas las DLQ " + objetivo;
    }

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
