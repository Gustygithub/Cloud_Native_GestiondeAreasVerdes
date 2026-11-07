package com.areasverdes.metricas.service;

import com.areasverdes.metricas.config.MetricasKafkaProperties;
import com.areasverdes.metricas.dto.MetricasGlobalesResponse;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Server-Sent Events de las métricas en vivo (GET /api/metricas/stream). Envía el evento 'metricas'
 * cada 1 s y, además, apenas cambian las métricas (agrupando los cambios en ventanas de 250 ms para
 * no saturar al navegador con cientos de eventos por segundo). El envío corre en el hilo del scheduler,
 * nunca en el hilo del listener de Kafka, así un cliente lento no frena el consumo.
 * Los emisores que vencen, se cierran o fallan al escribir se eliminan de la lista.
 */
@Service
public class MetricasStreamService {

    private static final Logger log = LoggerFactory.getLogger(MetricasStreamService.class);

    static final String NOMBRE_EVENTO = "metricas";

    private final MetricasService metricasService;
    private final long timeoutMs;
    private final long intervaloMs;
    private final List<SseEmitter> emisores = new CopyOnWriteArrayList<>();
    private final AtomicBoolean hayCambios = new AtomicBoolean(false);
    private final AtomicLong ultimoEnvioMs = new AtomicLong(0);
    private final AtomicLong secuencia = new AtomicLong(0);

    public MetricasStreamService(MetricasService metricasService, MetricasKafkaProperties propiedades) {
        this.metricasService = metricasService;
        this.timeoutMs = propiedades.sse().timeoutMs();
        this.intervaloMs = propiedades.sse().intervaloMs();
    }

    public SseEmitter suscribir() {
        SseEmitter emisor = new SseEmitter(timeoutMs);
        emisor.onCompletion(() -> emisores.remove(emisor));
        emisor.onTimeout(() -> {
            emisores.remove(emisor);
            emisor.complete();
        });
        emisor.onError(error -> emisores.remove(emisor));
        emisores.add(emisor);
        // Primer envío inmediato: el panel no espera al próximo tick para mostrar datos.
        enviar(emisor, metricasService.metricasGlobales());
        log.info("[SSE] Cliente suscrito al stream de métricas (activos={})", emisores.size());
        return emisor;
    }

    public int clientesConectados() {
        return emisores.size();
    }

    @EventListener
    public void alActualizarMetricas(MetricasActualizadasEvent evento) {
        hayCambios.set(true);
    }

    /** Cada 250 ms: envía si hubo cambios o si pasó el intervalo periódico (1 s). */
    @Scheduled(fixedRate = 250)
    public void difundirSiCorresponde() {
        if (emisores.isEmpty()) {
            hayCambios.set(false);
            return;
        }
        long ahora = System.currentTimeMillis();
        boolean vencioIntervalo = ahora - ultimoEnvioMs.get() >= intervaloMs;
        if (hayCambios.getAndSet(false) || vencioIntervalo) {
            ultimoEnvioMs.set(ahora);
            difundir();
        }
    }

    void difundir() {
        MetricasGlobalesResponse metricas = metricasService.metricasGlobales();
        for (SseEmitter emisor : emisores) {
            enviar(emisor, metricas);
        }
    }

    private void enviar(SseEmitter emisor, MetricasGlobalesResponse metricas) {
        try {
            emisor.send(SseEmitter.event()
                    .name(NOMBRE_EVENTO)
                    .id(String.valueOf(secuencia.incrementAndGet()))
                    .data(metricas, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException ex) {
            // Cliente desconectado (pestaña cerrada, red caída) o emisor ya completado.
            emisores.remove(emisor);
            log.debug("[SSE] Cliente desconectado, se elimina el emisor: {}", ex.getMessage());
            try {
                emisor.complete();
            } catch (RuntimeException ignorada) {
                // ya estaba cerrado
            }
        }
    }

    @PreDestroy
    void cerrarTodos() {
        for (SseEmitter emisor : emisores) {
            try {
                emisor.complete();
            } catch (RuntimeException ignorada) {
                // ya estaba cerrado
            }
        }
        emisores.clear();
    }
}
