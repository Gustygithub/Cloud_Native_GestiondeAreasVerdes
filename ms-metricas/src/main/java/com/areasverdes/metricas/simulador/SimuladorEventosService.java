package com.areasverdes.metricas.simulador;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.config.MetricasKafkaProperties;
import com.areasverdes.metricas.dto.EstadoSimuladorResponse;
import com.areasverdes.metricas.dto.MensajeInvalidoResponse;
import com.areasverdes.metricas.exception.ConflictoSimuladorException;
import com.areasverdes.metricas.exception.KafkaDeshabilitadoException;
import com.areasverdes.metricas.exception.SolicitudInvalidaException;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Simulador de carga para la demo: publica eventos sintéticos válidos en los tópicos de reportes y
 * mantenimientos (key = areaVerdeId) a N eventos/segundo durante M segundos. Sirve para ver el flujo
 * continuo en el panel y el consumer lag en Kafka UI. Un único hilo emite en ticks de 100 ms.
 */
@Service
public class SimuladorEventosService {

    private static final Logger log = LoggerFactory.getLogger(SimuladorEventosService.class);

    static final long TICK_MS = 100;
    static final String TIPO_INVALIDO_JSON = "json";
    static final String TIPO_INVALIDO_VALIDACION = "validacion";

    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final MetricasKafkaProperties propiedades;
    private final Clock reloj;
    private final ScheduledExecutorService ejecutor;

    private Corrida corrida;
    private Corrida ultimaCorrida;

    /** Parámetros y contadores de una corrida del simulador. */
    private static final class Corrida {
        final int eventosPorSegundo;
        final int duracionSegundos;
        final Instant iniciadoEn;
        final Instant finalizaEn;
        final GeneradorEventosSimulados generador;
        final AtomicLong enviados = new AtomicLong();
        final AtomicLong errores = new AtomicLong();
        double acumulado;
        volatile boolean activa = true;
        ScheduledFuture<?> tarea;

        Corrida(int eventosPorSegundo, int duracionSegundos, Instant iniciadoEn, GeneradorEventosSimulados generador) {
            this.eventosPorSegundo = eventosPorSegundo;
            this.duracionSegundos = duracionSegundos;
            this.iniciadoEn = iniciadoEn;
            this.finalizaEn = iniciadoEn.plusSeconds(duracionSegundos);
            this.generador = generador;
        }
    }

    @Autowired
    public SimuladorEventosService(KafkaTemplate<String, Object> kafkaTemplate, MetricasKafkaProperties propiedades) {
        this(kafkaTemplate, propiedades, Clock.systemUTC());
    }

    SimuladorEventosService(KafkaTemplate<String, Object> kafkaTemplate, MetricasKafkaProperties propiedades, Clock reloj) {
        this.kafkaTemplate = kafkaTemplate;
        this.propiedades = propiedades;
        this.reloj = reloj;
        this.ejecutor = Executors.newSingleThreadScheduledExecutor(tarea -> {
            Thread hilo = new Thread(tarea, "simulador-kafka");
            hilo.setDaemon(true);
            return hilo;
        });
    }

    public synchronized EstadoSimuladorResponse iniciar(int eventosPorSegundo, int duracionSegundos) {
        exigirKafkaHabilitado();
        int maxEps = propiedades.simulador().maxEventosPorSegundo();
        int maxDuracion = propiedades.simulador().maxDuracionSegundos();
        if (eventosPorSegundo < 1 || eventosPorSegundo > maxEps) {
            throw new SolicitudInvalidaException("eventosPorSegundo: debe estar entre 1 y " + maxEps);
        }
        if (duracionSegundos < 1 || duracionSegundos > maxDuracion) {
            throw new SolicitudInvalidaException("duracionSegundos: debe estar entre 1 y " + maxDuracion);
        }
        if (corrida != null && corrida.activa) {
            throw new ConflictoSimuladorException("El simulador ya está corriendo; deténgalo antes de iniciar otra corrida");
        }
        Instant ahora = reloj.instant();
        GeneradorEventosSimulados generador = new GeneradorEventosSimulados(new Random(), reloj, ahora.toEpochMilli());
        Corrida nueva = new Corrida(eventosPorSegundo, duracionSegundos, ahora, generador);
        nueva.tarea = ejecutor.scheduleAtFixedRate(() -> tick(nueva), 0, TICK_MS, TimeUnit.MILLISECONDS);
        corrida = nueva;
        ultimaCorrida = nueva;
        log.info("[SIMULADOR] Iniciado: {} eventos/s durante {} s", eventosPorSegundo, duracionSegundos);
        return estado();
    }

    public synchronized EstadoSimuladorResponse detener() {
        if (corrida != null && corrida.activa) {
            finalizar(corrida, "detenido por solicitud");
        }
        return estado();
    }

    public synchronized EstadoSimuladorResponse estado() {
        int maxEps = propiedades.simulador().maxEventosPorSegundo();
        Corrida c = ultimaCorrida;
        if (c == null) {
            return new EstadoSimuladorResponse(false, 0, 0, null, null, 0, 0, maxEps);
        }
        return new EstadoSimuladorResponse(c.activa, c.eventosPorSegundo, c.duracionSegundos, c.iniciadoEn,
                c.finalizaEn, c.enviados.get(), c.errores.get(), maxEps);
    }

    /**
     * Publica un mensaje que NO cumple el contrato para demostrar el Dead Letter Topic:
     * "json" = bytes que no son JSON (falla la deserialización); "validacion" = JSON bien formado
     * pero sin campos obligatorios (falla jakarta.validation). Ninguno se reintenta: van directo al DLT.
     * <p>
     * El tópico es compartido: cada grupo que lo lee (metricas-tiempo-real y areas-reportes-sync de ms-areas)
     * rechaza el mensaje y deja SU propia copia en el DLT. El panel distingue el grupo de origen
     * (header kafka_dlt-original-consumer-group) y en {@code eventosDlt} cuenta solo la de este grupo.
     */
    public MensajeInvalidoResponse publicarInvalido(String tipo) {
        exigirKafkaHabilitado();
        String topico = KafkaTopicos.REPORTES_EVENTOS;
        String key = String.valueOf(GeneradorEventosSimulados.PRIMERA_AREA);
        String contenido;
        Object payload;
        if (TIPO_INVALIDO_JSON.equalsIgnoreCase(tipo)) {
            contenido = "{\"eventId\": \"roto\", \"tipo\": REPORTE_CREADO, esto no es JSON";
            payload = contenido.getBytes(StandardCharsets.UTF_8);
        } else if (TIPO_INVALIDO_VALIDACION.equalsIgnoreCase(tipo)) {
            Map<String, Object> sinCamposObligatorios = new LinkedHashMap<>();
            sinCamposObligatorios.put("eventId", "");
            sinCamposObligatorios.put("tipo", "REPORTE_INVENTADO");
            sinCamposObligatorios.put("origen", GeneradorEventosSimulados.ORIGEN);
            sinCamposObligatorios.put("areaVerdeId", GeneradorEventosSimulados.PRIMERA_AREA);
            payload = sinCamposObligatorios;
            contenido = sinCamposObligatorios.toString();
        } else {
            throw new SolicitudInvalidaException("tipo: valor no permitido '" + tipo + "' (valores válidos: json, validacion)");
        }
        kafkaTemplate.send(topico, key, payload).whenComplete((resultado, error) -> {
            if (error != null) {
                log.warn("[SIMULADOR] No se pudo publicar el mensaje inválido ({}): {}", tipo, error.getMessage());
            } else {
                log.info("[SIMULADOR] Mensaje inválido ({}) publicado en {} partición={} offset={}", tipo, topico,
                        resultado.getRecordMetadata().partition(), resultado.getRecordMetadata().offset());
            }
        });
        String mensaje = TIPO_INVALIDO_JSON.equalsIgnoreCase(tipo)
                ? "Mensaje con JSON mal formado publicado: falla la deserialización y va directo a " + topico + KafkaTopicos.SUFIJO_DLT
                : "Evento sin campos obligatorios publicado: falla la validación y va directo a " + topico + KafkaTopicos.SUFIJO_DLT;
        return new MensajeInvalidoResponse(tipo.toLowerCase(), topico, key, contenido, topico + KafkaTopicos.SUFIJO_DLT, mensaje);
    }

    private void tick(Corrida actual) {
        try {
            if (!actual.activa) {
                return;
            }
            if (!reloj.instant().isBefore(actual.finalizaEn)) {
                synchronized (this) {
                    finalizar(actual, "duración cumplida");
                }
                return;
            }
            actual.acumulado += actual.eventosPorSegundo * (TICK_MS / 1000.0);
            int cantidad = (int) actual.acumulado;
            actual.acumulado -= cantidad;
            for (int i = 0; i < cantidad && actual.activa; i++) {
                EventoSimulado evento = actual.generador.siguiente();
                kafkaTemplate.send(evento.topico(), evento.key(), evento.payload()).whenComplete((resultado, error) -> {
                    if (error != null) {
                        actual.errores.incrementAndGet();
                        log.debug("[SIMULADOR] Error al publicar en {}: {}", evento.topico(), error.getMessage());
                    } else {
                        actual.enviados.incrementAndGet();
                    }
                });
            }
        } catch (RuntimeException ex) {
            // Una excepción no capturada cancelaría la tarea periódica en silencio.
            actual.errores.incrementAndGet();
            log.warn("[SIMULADOR] Error en el tick del simulador: {}", ex.getMessage());
        }
    }

    private void finalizar(Corrida actual, String motivo) {
        if (!actual.activa) {
            return;
        }
        actual.activa = false;
        if (actual.tarea != null) {
            actual.tarea.cancel(false);
        }
        if (corrida == actual) {
            corrida = null;
        }
        log.info("[SIMULADOR] Finalizado ({}): enviados={} errores={}", motivo, actual.enviados.get(), actual.errores.get());
    }

    private void exigirKafkaHabilitado() {
        if (!propiedades.estaHabilitado()) {
            log.info("[SIMULADOR] Kafka deshabilitado (app.kafka.habilitado=false): se omite la publicación");
            throw new KafkaDeshabilitadoException("La integración con Kafka está deshabilitada (app.kafka.habilitado=false)");
        }
    }

    @PreDestroy
    void apagar() {
        ejecutor.shutdownNow();
    }
}
