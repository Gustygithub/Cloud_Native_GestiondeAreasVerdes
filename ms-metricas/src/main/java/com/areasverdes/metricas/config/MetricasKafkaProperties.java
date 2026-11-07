package com.areasverdes.metricas.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Propiedades propias de la integración con Kafka ({@code app.kafka.*} en application.yml).
 *
 * @param habilitado  si es false no se crean listeners ni se publica en Kafka (los productores loguean y omiten)
 * @param topicos     factor de replicación y min.insync.replicas de los tópicos que declara este servicio
 * @param reintentos  backoff exponencial antes de mandar un mensaje al DLT
 * @param simulador   límites del generador de eventos sintéticos
 * @param sse         parámetros del stream Server-Sent Events
 */
@ConfigurationProperties(prefix = "app.kafka")
public record MetricasKafkaProperties(Boolean habilitado, Topicos topicos, Reintentos reintentos,
                                      Simulador simulador, Sse sse) {

    public MetricasKafkaProperties {
        habilitado = habilitado == null || habilitado;
        topicos = topicos == null ? new Topicos(null, null) : topicos;
        reintentos = reintentos == null ? new Reintentos(null, null, null) : reintentos;
        simulador = simulador == null ? new Simulador(null, null) : simulador;
        sse = sse == null ? new Sse(null, null) : sse;
    }

    public boolean estaHabilitado() {
        return Boolean.TRUE.equals(habilitado);
    }

    /** En producción 3 réplicas y min.insync.replicas=2; en tests con broker embebido, 1 y 1. */
    public record Topicos(Integer replicas, Integer minIsr) {
        public Topicos {
            replicas = replicas == null ? 3 : replicas;
            minIsr = minIsr == null ? 2 : minIsr;
        }
    }

    /** Backoff exponencial: intervalo inicial, multiplicador y cantidad máxima de reintentos. */
    public record Reintentos(Long intervaloInicialMs, Double multiplicador, Integer maximo) {
        public Reintentos {
            intervaloInicialMs = intervaloInicialMs == null ? 1000L : intervaloInicialMs;
            multiplicador = multiplicador == null ? 2.0 : multiplicador;
            maximo = maximo == null ? 3 : maximo;
        }
    }

    /** Tope de eventos por segundo y de duración de una corrida del simulador. */
    public record Simulador(Integer maxEventosPorSegundo, Integer maxDuracionSegundos) {
        public Simulador {
            maxEventosPorSegundo = maxEventosPorSegundo == null ? 500 : maxEventosPorSegundo;
            maxDuracionSegundos = maxDuracionSegundos == null ? 3600 : maxDuracionSegundos;
        }
    }

    /** Timeout del SseEmitter (el cliente reconecta al vencer) y período del envío periódico. */
    public record Sse(Long timeoutMs, Long intervaloMs) {
        public Sse {
            timeoutMs = timeoutMs == null ? 1_800_000L : timeoutMs;
            intervaloMs = intervaloMs == null ? 1000L : intervaloMs;
        }
    }
}
