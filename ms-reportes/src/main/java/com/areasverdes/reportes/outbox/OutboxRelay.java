package com.areasverdes.reportes.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.core.ReturnedMessage;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Publica los eventos PENDIENTE del outbox y los marca ENVIADO SOLO cuando el broker los confirma
 * (publisher confirm ack) sin devolverlos (return). Ante nack, return o timeout del confirm suma un
 * intento, guarda el error y espera (backoff) antes de reintentar; al llegar al máximo pasa a FALLIDO.
 *
 * - Orden: en orden de creación, y un evento no sale si hay uno anterior del MISMO agregado sin
 *   enviar (PENDIENTE en espera o FALLIDO). Los de otros agregados no se bloquean.
 * - Broker caído: no cuenta como intento del evento. Se avisa una vez y se reintenta en el próximo ciclo.
 * - Se dispara tras cada commit (envío inmediato) y además cada outbox.intervalo-ms (red de seguridad).
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final long BACKOFF_INICIAL_MS = 2_000;

    private final OutboxEventoRepository repository;
    private final RabbitTemplate rabbitTemplate;
    private final OutboxProperties props;

    private final ReentrantLock enCurso = new ReentrantLock();
    private final AtomicBoolean otraPasada = new AtomicBoolean(false);
    private final AtomicBoolean brokerCaidoAvisado = new AtomicBoolean(false);
    private final ExecutorService envioInmediato = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "outbox-relay");
        t.setDaemon(true);
        return t;
    });

    public OutboxRelay(OutboxEventoRepository repository, RabbitTemplate rabbitTemplate, OutboxProperties props) {
        this.repository = repository;
        this.rabbitTemplate = rabbitTemplate;
        this.props = props;
    }

    /** Pide una pasada en segundo plano (tras un commit) sin bloquear al que llama. */
    public void solicitarEnvio() {
        if (props.envioInmediato()) {
            envioInmediato.execute(this::procesar);
        }
    }

    @Scheduled(fixedDelayString = "${outbox.intervalo-ms:2000}", initialDelayString = "${outbox.intervalo-ms:2000}")
    public void ciclo() {
        if (props.programadoHabilitado()) { // @EnableScheduling es global: se respeta la propiedad acá
            procesar();
        }
    }

    /** Una pasada por los pendientes. Si ya hay una en curso, se pide que repita al terminar. */
    public void procesar() {
        if (!enCurso.tryLock()) {
            otraPasada.set(true);
            return;
        }
        try {
            do {
                otraPasada.set(false);
                pasada();
            } while (otraPasada.get());
        } catch (RuntimeException e) {
            // Nunca dejar que un error inesperado mate el scheduler: se reintenta en el próximo ciclo.
            log.error("[OUTBOX] Error inesperado en el relay: {}", e.toString());
        } finally {
            enCurso.unlock();
        }
    }

    private void pasada() {
        List<OutboxEvento> candidatos = repository.findTop200ByEstadoInOrderByIdAsc(
                EnumSet.of(EstadoOutbox.PENDIENTE, EstadoOutbox.FALLIDO));
        Set<String> bloqueados = new HashSet<>();
        Instant ahora = Instant.now();

        for (OutboxEvento evento : candidatos) {
            if (bloqueados.contains(evento.getAgregado())) {
                continue;
            }
            if (evento.getEstado() == EstadoOutbox.FALLIDO
                    || (evento.getProximoIntentoEn() != null && evento.getProximoIntentoEn().isAfter(ahora))) {
                bloqueados.add(evento.getAgregado());
                continue;
            }

            Resultado resultado;
            try {
                resultado = publicar(evento);
            } catch (AmqpException e) {
                if (brokerCaidoAvisado.compareAndSet(false, true)) {
                    log.warn("[OUTBOX] Broker no disponible ({}); los eventos quedan PENDIENTE y se reintenta en el próximo ciclo",
                            e.getMessage());
                }
                return; // sin broker no tiene sentido seguir con el resto de esta pasada
            }
            if (brokerCaidoAvisado.compareAndSet(true, false)) {
                log.info("[OUTBOX] Conexión con el broker restablecida: se reanuda el envío");
            }

            if (resultado.ok()) {
                evento.marcarEnviado();
                repository.save(evento);
                log.info("[OUTBOX] Evento #{} ENVIADO ({})", evento.getId(), evento.getRoutingKey());
            } else {
                bloqueados.add(evento.getAgregado());
                registrarFallo(evento, resultado.error());
            }
        }
    }

    private void registrarFallo(OutboxEvento evento, String error) {
        long espera = Math.min(props.backoffMaximoMs(), BACKOFF_INICIAL_MS << Math.min(evento.getIntentos(), 20));
        boolean fallido = evento.registrarFallo(error, props.maxIntentos(), Instant.now().plusMillis(espera));
        repository.save(evento);
        if (fallido) {
            log.error("[OUTBOX] Evento #{} FALLIDO tras {} intentos (último error: {})", evento.getId(), evento.getIntentos(), error);
        } else {
            log.warn("[OUTBOX] Evento #{} sin confirmar ({}); intento {}/{}, se reintenta en {} s",
                    evento.getId(), error, evento.getIntentos(), props.maxIntentos(), espera / 1000);
        }
    }

    /** Publica y espera el confirm. Lanza AmqpException si el broker no está disponible. */
    Resultado publicar(OutboxEvento evento) {
        CorrelacionPublicacion correlacion = new CorrelacionPublicacion(
                "outbox-reportes-" + evento.getId(), evento.getExchange(), evento.getRoutingKey());
        Message mensaje = MessageBuilder.withBody(evento.getPayload().getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setContentEncoding(StandardCharsets.UTF_8.name())
                .setMessageId(correlacion.getId()) // estable entre reintentos: sirve para deduplicar
                .setHeader("__TypeId__", evento.getTipo())
                .setDeliveryMode(MessageDeliveryMode.PERSISTENT)
                .build();

        rabbitTemplate.send(evento.getExchange(), evento.getRoutingKey(), mensaje, correlacion);

        CorrelationData.Confirm confirm;
        try {
            confirm = correlacion.getFuture().get(props.timeoutConfirmMs(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            return Resultado.fallo("timeout: sin confirm del broker en " + props.timeoutConfirmMs() + " ms");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Resultado.fallo("interrumpido esperando el confirm");
        } catch (Exception e) {
            return Resultado.fallo("error esperando el confirm: " + e.getMessage());
        }

        ReturnedMessage devuelto = correlacion.getReturned();
        if (devuelto != null) {
            return Resultado.fallo("return " + devuelto.getReplyCode() + " " + devuelto.getReplyText()
                    + " (" + devuelto.getExchange() + "/" + devuelto.getRoutingKey() + ")");
        }
        if (!confirm.isAck()) {
            return Resultado.fallo("nack: " + confirm.getReason());
        }
        return Resultado.ack();
    }

    @PreDestroy
    void detener() {
        envioInmediato.shutdownNow();
    }

    record Resultado(boolean ok, String error) {
        static Resultado ack() {
            return new Resultado(true, null);
        }

        static Resultado fallo(String error) {
            return new Resultado(false, error);
        }
    }
}
