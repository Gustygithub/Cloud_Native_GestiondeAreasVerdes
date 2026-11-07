package com.areasverdes.kafkaadmin.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reglas y tiempos del administrador ({@code kafka-admin.*} en application.yml): timeouts del
 * AdminClient, tópicos que no se pueden eliminar por la API (protegidos) y la especificación que
 * el contrato fija para cada tópico de la plataforma (particiones, RF y configs).
 */
@ConfigurationProperties(prefix = "kafka-admin")
public record KafkaAdminProperties(
        @DefaultValue("5000") int requestTimeoutMs,
        @DefaultValue("10000") int apiTimeoutMs,
        List<String> protegidos,
        Map<String, EspecificacionTopico> plataforma) {

    public KafkaAdminProperties {
        protegidos = protegidos == null ? List.of() : List.copyOf(protegidos);
        // TreeMap: la verificación devuelve los tópicos siempre en el mismo orden.
        plataforma = plataforma == null ? Map.of() : Collections.unmodifiableMap(new TreeMap<>(plataforma));
        if (apiTimeoutMs < requestTimeoutMs) {
            // Kafka exige default.api.timeout.ms >= request.timeout.ms.
            apiTimeoutMs = requestTimeoutMs;
        }
    }

    /** Protegidos = los listados explícitamente más todos los que tienen especificación de plataforma. */
    public Set<String> protegidosComoConjunto() {
        Set<String> todos = new HashSet<>(protegidos);
        todos.addAll(plataforma.keySet());
        return Set.copyOf(todos);
    }

    /**
     * Lo que el contrato compartido exige a un tópico de la plataforma. {@code configs} son las
     * configs de tópico esperadas (cleanup.policy, retention.ms, min.insync.replicas, ...).
     */
    public record EspecificacionTopico(Integer particiones, Integer replicas, Map<String, String> configs) {

        public EspecificacionTopico {
            configs = configs == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(configs));
        }

        /** min.insync.replicas que fija el contrato, o null si la especificación no lo indica. */
        public Integer minIsr() {
            String valor = configs.get("min.insync.replicas");
            return valor == null ? null : Integer.valueOf(valor.trim());
        }
    }
}
