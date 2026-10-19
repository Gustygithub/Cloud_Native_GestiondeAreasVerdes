package com.areasverdes.rabbitadmin.service;

import com.areasverdes.rabbitadmin.config.ManagementProperties;
import com.areasverdes.rabbitadmin.config.RabbitAdminProperties;
import com.areasverdes.rabbitadmin.dto.BindingRequest;
import com.areasverdes.rabbitadmin.dto.BindingResponse;
import com.areasverdes.rabbitadmin.dto.ExchangeRequest;
import com.areasverdes.rabbitadmin.dto.ExchangeResponse;
import com.areasverdes.rabbitadmin.dto.QueueRequest;
import com.areasverdes.rabbitadmin.dto.QueueResponse;
import com.areasverdes.rabbitadmin.dto.TipoCola;
import com.areasverdes.rabbitadmin.dto.TipoExchange;
import com.areasverdes.rabbitadmin.exception.BrokerNoDisponibleException;
import com.areasverdes.rabbitadmin.exception.ConflictoRabbitException;
import com.areasverdes.rabbitadmin.exception.RecursoNoEncontradoException;
import com.areasverdes.rabbitadmin.exception.RecursoProtegidoException;
import com.areasverdes.rabbitadmin.exception.SolicitudInvalidaException;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.ShutdownSignalException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Toda la lógica de RabbitMQ del administrador. Escribir (crear/eliminar) usa {@link AmqpAdmin}
 * por el canal AMQP; leer (listar/consultar) usa la HTTP API de gestión, porque AmqpAdmin no
 * sabe listar. Los controllers solo llaman a esta clase y no conocen ni Spring AMQP ni el cliente
 * de RabbitMQ: los errores del broker salen traducidos a excepciones de dominio.
 */
@Service
public class RabbitAdminService {

    private static final Logger log = LoggerFactory.getLogger(RabbitAdminService.class);

    private static final ParameterizedTypeReference<List<Map<String, Object>>> LISTA =
            new ParameterizedTypeReference<>() {
            };
    private static final ParameterizedTypeReference<Map<String, Object>> OBJETO =
            new ParameterizedTypeReference<>() {
            };

    private final AmqpAdmin amqpAdmin;
    private final RestClient gestion;
    private final Set<String> protegidos;
    private final List<String> prefijosReservados;
    private final String vhost;
    private final String urlGestion;

    public RabbitAdminService(AmqpAdmin amqpAdmin,
                              @Qualifier("managementRestClient") RestClient gestion,
                              RabbitAdminProperties reglas,
                              ManagementProperties propiedadesGestion) {
        this.amqpAdmin = amqpAdmin;
        this.gestion = gestion;
        this.protegidos = reglas.protegidosComoConjunto();
        this.prefijosReservados = reglas.prefijosReservados();
        this.vhost = propiedadesGestion.vhost();
        this.urlGestion = propiedadesGestion.url();
    }

    // ------------------------------------------------------------------ colas

    public QueueResponse crearCola(QueueRequest solicitud) {
        String nombre = solicitud.name();
        validarNombreLibre(nombre, "cola");

        TipoCola tipo = solicitud.tipoEfectivo();
        boolean durable = solicitud.esDurable();
        if (tipo == TipoCola.QUORUM && !durable) {
            throw new SolicitudInvalidaException("Una cola quorum debe ser durable (durable=true)");
        }
        if (StringUtils.hasText(solicitud.deadLetterRoutingKey()) && !StringUtils.hasText(solicitud.deadLetterExchange())) {
            throw new SolicitudInvalidaException("deadLetterRoutingKey requiere deadLetterExchange");
        }

        Map<String, Object> argumentos = new LinkedHashMap<>();
        if (tipo == TipoCola.QUORUM) {
            argumentos.put("x-queue-type", tipo.valor());
        }
        if (StringUtils.hasText(solicitud.deadLetterExchange())) {
            argumentos.put("x-dead-letter-exchange", solicitud.deadLetterExchange());
        }
        if (StringUtils.hasText(solicitud.deadLetterRoutingKey())) {
            argumentos.put("x-dead-letter-routing-key", solicitud.deadLetterRoutingKey());
        }
        if (solicitud.ttlMs() != null) {
            argumentos.put("x-message-ttl", numeroAmqp(solicitud.ttlMs()));
        }
        if (solicitud.maxLength() != null) {
            argumentos.put("x-max-length", numeroAmqp(solicitud.maxLength()));
        }

        Queue cola = new Queue(nombre, durable, false, false, argumentos);
        enBroker(() -> amqpAdmin.declareQueue(cola),
                "La cola '" + nombre + "' ya existe con otros argumentos (durable, tipo, TTL, dead letter...)");

        return new QueueResponse(nombre, durable, tipo.valor(), 0, 0, null, argumentos, false);
    }

    public List<QueueResponse> listarColas() {
        List<Map<String, Object>> colas = consultar("/api/queues/{vhost}", LISTA, "Las colas", vhost);
        return colas.stream().map(c -> QueueResponse.desdeGestion(c, esProtegido(String.valueOf(c.get("name"))))).toList();
    }

    public QueueResponse obtenerCola(String nombre) {
        Map<String, Object> cola = consultar("/api/queues/{vhost}/{nombre}", OBJETO, "La cola '" + nombre + "'", vhost, nombre);
        return QueueResponse.desdeGestion(cola, esProtegido(nombre));
    }

    public void eliminarCola(String nombre, boolean soloSiSinConsumidores, boolean soloSiVacia) {
        rechazarSiProtegido(nombre, "eliminar");
        exigirExistencia("queues", nombre, "La cola '" + nombre + "'");

        enBroker(() -> {
            amqpAdmin.deleteQueue(nombre, soloSiSinConsumidores, soloSiVacia);
            return null;
        }, "No se pudo eliminar la cola '" + nombre + "': tiene consumidores (ifUnused) o mensajes (ifEmpty)");
    }

    // -------------------------------------------------------------- exchanges

    public ExchangeResponse crearExchange(ExchangeRequest solicitud) {
        String nombre = solicitud.name();
        validarNombreLibre(nombre, "exchange");

        boolean durable = solicitud.esDurable();
        Exchange exchange = construirExchange(nombre, solicitud.type(), durable);
        enBroker(() -> {
            amqpAdmin.declareExchange(exchange);
            return null;
        }, "El exchange '" + nombre + "' ya existe con otros argumentos (tipo o durabilidad distintos)");

        return new ExchangeResponse(nombre, solicitud.type().valor(), durable, false);
    }

    public List<ExchangeResponse> listarExchanges() {
        List<Map<String, Object>> exchanges = consultar("/api/exchanges/{vhost}", LISTA, "Los exchanges", vhost);
        return exchanges.stream()
                // El exchange por defecto ("") existe siempre y no se administra.
                .filter(e -> e.get("name") != null && !e.get("name").toString().isEmpty())
                .map(e -> ExchangeResponse.desdeGestion(e, esProtegido(String.valueOf(e.get("name")))))
                .toList();
    }

    public void eliminarExchange(String nombre) {
        rechazarSiProtegido(nombre, "eliminar");
        exigirExistencia("exchanges", nombre, "El exchange '" + nombre + "'");

        enBroker(() -> {
            amqpAdmin.deleteExchange(nombre);
            return null;
        }, "No se pudo eliminar el exchange '" + nombre + "'");
    }

    // --------------------------------------------------------------- bindings

    public BindingResponse crearBinding(BindingRequest solicitud) {
        String cola = solicitud.queue();
        String exchange = solicitud.exchange();
        String routingKey = solicitud.routingKeyEfectiva();

        exigirExistencia("queues", cola, "La cola '" + cola + "'");
        Map<String, Object> datosExchange = consultar("/api/exchanges/{vhost}/{nombre}", OBJETO,
                "El exchange '" + exchange + "'", vhost, exchange);

        TipoExchange tipo = tipoDe(datosExchange);
        if (tipo != null && tipo.requiereRoutingKey() && !StringUtils.hasText(routingKey)) {
            throw new SolicitudInvalidaException("La routingKey es obligatoria: el exchange '" + exchange
                    + "' es de tipo " + tipo.valor());
        }

        Binding binding = new Binding(cola, Binding.DestinationType.QUEUE, exchange, routingKey, null);
        enBroker(() -> {
            amqpAdmin.declareBinding(binding);
            return null;
        }, "No se pudo crear el binding " + exchange + " -> " + cola);

        return new BindingResponse(cola, exchange, routingKey, esProtegido(cola));
    }

    public List<BindingResponse> listarBindings(String cola) {
        List<Map<String, Object>> bindings = StringUtils.hasText(cola)
                ? consultar("/api/queues/{vhost}/{nombre}/bindings", LISTA, "La cola '" + cola + "'", vhost, cola)
                : consultar("/api/bindings/{vhost}", LISTA, "Los bindings", vhost);

        return bindings.stream()
                .filter(RabbitAdminService::esBindingHaciaCola)
                .map(b -> BindingResponse.desdeGestion(b, esProtegido(String.valueOf(b.get("destination")))))
                .toList();
    }

    public void eliminarBinding(String cola, String exchange, String routingKey) {
        String rk = routingKey == null ? "" : routingKey;
        // Los bindings de las colas del sistema son parte de la topología: sin ellos la demo se rompe.
        // Los bindings que un admin agrega a un exchange protegido desde una cola propia sí se pueden quitar.
        if (esProtegido(cola)) {
            throw new RecursoProtegidoException("La cola '" + cola + "' es parte de la topología del sistema: "
                    + "no se pueden eliminar sus bindings");
        }

        List<Map<String, Object>> bindings = consultar("/api/queues/{vhost}/{nombre}/bindings", LISTA,
                "La cola '" + cola + "'", vhost, cola);
        boolean existe = bindings.stream().filter(RabbitAdminService::esBindingHaciaCola)
                .anyMatch(b -> exchange.equals(b.get("source")) && rk.equals(String.valueOf(b.get("routing_key"))));
        if (!existe) {
            throw new RecursoNoEncontradoException("No existe un binding " + exchange + " -> " + cola
                    + " con routingKey '" + rk + "'");
        }

        Binding binding = new Binding(cola, Binding.DestinationType.QUEUE, exchange, rk, null);
        enBroker(() -> {
            amqpAdmin.removeBinding(binding);
            return null;
        }, "No se pudo eliminar el binding " + exchange + " -> " + cola);
    }

    // ---------------------------------------------------------------- reglas

    private boolean esProtegido(String nombre) {
        return protegidos.contains(nombre) || tienePrefijoReservado(nombre);
    }

    private boolean tienePrefijoReservado(String nombre) {
        return prefijosReservados.stream().anyMatch(nombre::startsWith);
    }

    /** Para crear: el prefijo reservado es un error de datos (400); un nombre de la topología, un conflicto (409). */
    private void validarNombreLibre(String nombre, String tipoRecurso) {
        if (tienePrefijoReservado(nombre)) {
            throw new SolicitudInvalidaException("El nombre del " + tipoRecurso + " no puede empezar con "
                    + prefijosReservados.stream().filter(nombre::startsWith).findFirst().orElse("") + " (prefijo reservado de RabbitMQ)");
        }
        rechazarSiProtegido(nombre, "crear");
    }

    private void rechazarSiProtegido(String nombre, String accion) {
        if (esProtegido(nombre)) {
            throw new RecursoProtegidoException("'" + nombre + "' es parte de la topología del sistema "
                    + "(rabbit-admin.protegidos o prefijo reservado de RabbitMQ): no se puede " + accion);
        }
    }

    private static boolean esBindingHaciaCola(Map<String, Object> binding) {
        // El binding implícito de cada cola con el exchange por defecto ("") no se administra.
        return "queue".equals(binding.get("destination_type"))
                && binding.get("source") != null && !"".equals(binding.get("source"));
    }

    private static TipoExchange tipoDe(Map<String, Object> exchange) {
        Object tipo = exchange.get("type");
        for (TipoExchange candidato : TipoExchange.values()) {
            if (candidato.valor().equals(tipo)) {
                return candidato;
            }
        }
        return null;
    }

    private static Exchange construirExchange(String nombre, TipoExchange tipo, boolean durable) {
        ExchangeBuilder builder = switch (tipo) {
            case DIRECT -> ExchangeBuilder.directExchange(nombre);
            case TOPIC -> ExchangeBuilder.topicExchange(nombre);
            case FANOUT -> ExchangeBuilder.fanoutExchange(nombre);
            case HEADERS -> ExchangeBuilder.headersExchange(nombre);
        };
        return builder.durable(durable).build();
    }

    /** RabbitMQ compara los argumentos con su tipo: se usa int cuando cabe para no chocar con otros clientes. */
    private static Object numeroAmqp(long valor) {
        return valor <= Integer.MAX_VALUE ? (Object) (int) valor : (Object) valor;
    }

    // ------------------------------------------------- API de gestión (lectura)

    private <T> T consultar(String ruta, ParameterizedTypeReference<T> tipo, String recurso, Object... variables) {
        try {
            return gestion.get().uri(ruta, variables).retrieve().body(tipo);
        } catch (HttpClientErrorException.NotFound e) {
            throw new RecursoNoEncontradoException(recurso + " no existe");
        } catch (HttpClientErrorException.Unauthorized | HttpClientErrorException.Forbidden e) {
            throw new BrokerNoDisponibleException("La API de gestión de RabbitMQ rechazó las credenciales "
                    + "(rabbitmq.management.user / password)", e);
        } catch (RestClientException e) {
            throw new BrokerNoDisponibleException("La API de gestión de RabbitMQ no responde en " + urlGestion
                    + ": " + e.getMessage(), e);
        }
    }

    private void exigirExistencia(String coleccion, String nombre, String descripcion) {
        consultar("/api/" + coleccion + "/{vhost}/{nombre}", OBJETO, descripcion, vhost, nombre);
    }

    // ------------------------------------------------- AMQP (escritura)

    private <T> T enBroker(Supplier<T> operacion, String mensajeConflicto) {
        try {
            return operacion.get();
        } catch (AmqpException e) {
            throw traducir(e, mensajeConflicto);
        }
    }

    private RuntimeException traducir(AmqpException e, String mensajeConflicto) {
        AMQP.Channel.Close cierre = cierreDeCanal(e);
        if (cierre == null) {
            return new BrokerNoDisponibleException("El broker RabbitMQ no está disponible: " + e.getMessage(), e);
        }
        String detalle = cierre.getReplyText();
        log.warn("[RABBIT-ADMIN] El broker rechazó la operación: {} {}", cierre.getReplyCode(), detalle);
        return switch (cierre.getReplyCode()) {
            case 404 -> new RecursoNoEncontradoException(detalle);
            // 406 PRECONDITION_FAILED, 403 ACCESS_REFUSED, 405 RESOURCE_LOCKED, 530 NOT_ALLOWED
            default -> new ConflictoRabbitException(mensajeConflicto + " [" + detalle + "]");
        };
    }

    /** El motivo de un error de canal viaja como causa: AmqpIOException → IOException → ShutdownSignalException. */
    private static AMQP.Channel.Close cierreDeCanal(Throwable error) {
        for (Throwable actual = error; actual != null; actual = actual.getCause() == actual ? null : actual.getCause()) {
            if (actual instanceof ShutdownSignalException senal && senal.getReason() instanceof AMQP.Channel.Close cierre) {
                return cierre;
            }
        }
        return null;
    }
}
