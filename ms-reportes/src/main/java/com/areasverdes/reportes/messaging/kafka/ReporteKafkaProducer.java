package com.areasverdes.reportes.messaging.kafka;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Metrics;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

/**
 * Productor de {@value KafkaTopics#REPORTES_EVENTOS}. Key = areaVerdeId: todos los eventos de una
 * misma área caen en la misma partición y se consumen en orden.
 *
 * Es "best effort" respecto de la petición HTTP: nunca propaga excepciones (ni síncronas ni del
 * envío asíncrono), así que un Kafka caído no afecta al reporte, al outbox ni a RabbitMQ.
 * Con el clúster disponible, la entrega la garantiza la configuración del productor (acks=all,
 * idempotencia, reintentos hasta delivery.timeout.ms).
 *
 * Decisión documentada (at-most-once ante una caída prolongada): si el envío falla tras agotar los
 * reintentos del cliente, el evento se registra en el log y se cuenta, pero NO se persiste ni se
 * reintenta después. El stream es analítico (métricas y sincronización); el hecho de negocio queda
 * en la base de datos y RabbitMQ lo entrega con su propio outbox. Para vigilarlo se exponen los
 * contadores Micrometer {@value #METRICA} con tag resultado = enviado | fallido | descartado
 * (registro global: los toma Actuator si se agrega).
 *
 * Circuito corto: tras un fallo SÍNCRONO del send() (típicamente timeout de metadata con el
 * clúster caído, que bloquea hasta max.block.ms) se omiten los envíos durante
 * app.kafka.productor.pausa-tras-fallo-ms, para no acumular N × max.block.ms en la cola.
 */
@Component
public class ReporteKafkaProducer {

    private static final Logger log = LoggerFactory.getLogger(ReporteKafkaProducer.class);

    static final String METRICA = "areasverdes.kafka.publicacion";
    static final long PAUSA_POR_DEFECTO_MS = 10_000;

    private final KafkaTemplate<String, ReporteKafkaEvent> kafkaTemplate;
    private final Validator validator;
    private final boolean habilitado;
    private final long pausaTrasFalloNanos;
    private final LongSupplier relojNanos;

    private final AtomicLong enviados = new AtomicLong();
    private final AtomicLong fallidos = new AtomicLong();
    private final AtomicLong descartados = new AtomicLong();
    /** Hasta cuándo (System.nanoTime) se omiten los envíos tras un fallo síncrono; 0 = circuito cerrado. */
    private volatile long pausadoHastaNanos;

    @Autowired
    public ReporteKafkaProducer(KafkaTemplate<String, ReporteKafkaEvent> reporteKafkaTemplate,
                                Validator validator,
                                @Value("${app.kafka.habilitado:true}") boolean habilitado,
                                @Value("${app.kafka.productor.pausa-tras-fallo-ms:10000}") long pausaTrasFalloMs) {
        this(reporteKafkaTemplate, validator, habilitado, pausaTrasFalloMs, System::nanoTime);
        registrarMetricas();
    }

    /** Para tests: sin métricas globales y con la pausa por defecto. */
    ReporteKafkaProducer(KafkaTemplate<String, ReporteKafkaEvent> reporteKafkaTemplate, Validator validator,
                         boolean habilitado) {
        this(reporteKafkaTemplate, validator, habilitado, PAUSA_POR_DEFECTO_MS, System::nanoTime);
    }

    ReporteKafkaProducer(KafkaTemplate<String, ReporteKafkaEvent> reporteKafkaTemplate, Validator validator,
                         boolean habilitado, long pausaTrasFalloMs, LongSupplier relojNanos) {
        this.kafkaTemplate = reporteKafkaTemplate;
        this.validator = validator;
        this.habilitado = habilitado;
        this.pausaTrasFalloNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0, pausaTrasFalloMs));
        this.relojNanos = relojNanos;
    }

    private void registrarMetricas() {
        registrar("enviado", enviados);
        registrar("fallido", fallidos);
        registrar("descartado", descartados);
    }

    private static void registrar(String resultado, AtomicLong contador) {
        FunctionCounter.builder(METRICA, contador, AtomicLong::get)
                .tag("topico", KafkaTopics.REPORTES_EVENTOS)
                .tag("resultado", resultado)
                .description("Eventos de reportes enviados, fallidos o descartados hacia Kafka")
                .register(Metrics.globalRegistry);
    }

    public void publicar(ReporteKafkaEvent evento) {
        if (!habilitado) {
            log.debug("[Kafka] Deshabilitado (app.kafka.habilitado=false): se omite {} del reporte #{}",
                    evento.tipo(), evento.reporteId());
            return;
        }
        long pausadoHasta = pausadoHastaNanos;
        if (pausadoHasta != 0 && relojNanos.getAsLong() - pausadoHasta < 0) {
            registrarDescartado(evento, "circuito abierto tras un fallo reciente del clúster");
            return;
        }
        Set<ConstraintViolation<ReporteKafkaEvent>> violaciones = validator.validate(evento);
        if (!violaciones.isEmpty()) {
            log.error("[Kafka] Evento {} inválido, no se publica: {}", evento.eventId(), describir(violaciones));
            return;
        }
        String key = String.valueOf(evento.areaVerdeId());
        try {
            kafkaTemplate.send(KafkaTopics.REPORTES_EVENTOS, key, evento).whenComplete((resultado, error) -> {
                if (error != null) {
                    fallidos.incrementAndGet();
                    log.error("[Kafka] Falló la publicación del evento {} ({} reporte #{}) en {}: {}",
                            evento.eventId(), evento.tipo(), evento.reporteId(), KafkaTopics.REPORTES_EVENTOS,
                            error.getMessage());
                    return;
                }
                enviados.incrementAndGet();
                var metadata = resultado.getRecordMetadata();
                log.info("[Kafka] {} reporte #{} publicado en {} partición {} offset {} (key={}, eventId={})",
                        evento.tipo(), evento.reporteId(), metadata.topic(), metadata.partition(),
                        metadata.offset(), key, evento.eventId());
            });
        } catch (RuntimeException e) {
            // p. ej. timeout de metadata (max.block.ms) con el clúster caído: se registra, se cuenta
            // y se abre el circuito para no bloquear max.block.ms por cada evento siguiente.
            fallidos.incrementAndGet();
            if (pausaTrasFalloNanos > 0) {
                pausadoHastaNanos = relojNanos.getAsLong() + pausaTrasFalloNanos;
            }
            log.error("[Kafka] No se pudo enviar el evento {} ({} reporte #{}): {}. Se omiten los envíos por {} ms",
                    evento.eventId(), evento.tipo(), evento.reporteId(), e.getMessage(),
                    TimeUnit.NANOSECONDS.toMillis(pausaTrasFalloNanos));
        }
    }

    /** Cuenta y registra un evento que no se intentó enviar (circuito abierto o cola llena). */
    public void registrarDescartado(ReporteKafkaEvent evento, String motivo) {
        descartados.incrementAndGet();
        log.warn("[Kafka] Evento {} ({} reporte #{}) descartado: {}",
                evento.eventId(), evento.tipo(), evento.reporteId(), motivo);
    }

    long enviados() { return enviados.get(); }
    long fallidos() { return fallidos.get(); }
    long descartados() { return descartados.get(); }

    private static String describir(Set<? extends ConstraintViolation<?>> violaciones) {
        return violaciones.stream()
                .map(v -> v.getPropertyPath() + " " + v.getMessage())
                .sorted()
                .collect(Collectors.joining(", "));
    }
}
