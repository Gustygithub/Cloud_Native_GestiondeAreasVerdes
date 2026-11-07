package com.areasverdes.kafkaadmin.service;

import com.areasverdes.kafkaadmin.exception.SolicitudInvalidaException;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;

/**
 * Configuraciones de tópico que la API permite fijar (whitelist) y cómo se valida cada valor antes
 * de enviarlo al broker. Cualquier otra clave se rechaza con 400: así un admin no puede, por
 * ejemplo, desactivar la limpieza del log o tocar parámetros de bajo nivel por error.
 */
public final class ReglasConfigTopico {

    /** Configs que el detalle del tópico muestra siempre, aunque tengan su valor por defecto. */
    public static final Set<String> CLAVES_MOSTRADAS = Set.of(
            "retention.ms", "retention.bytes", "cleanup.policy", "min.insync.replicas", "segment.ms");

    private static final Set<String> POLITICAS_LIMPIEZA = Set.of("delete", "compact", "compact,delete");
    private static final Set<String> COMPRESIONES = Set.of("uncompressed", "zstd", "lz4", "snappy", "gzip", "producer");
    private static final Set<String> TIPOS_TIMESTAMP = Set.of("CreateTime", "LogAppendTime");

    /** Clave permitida → validador que devuelve el valor normalizado (o lanza SolicitudInvalidaException). */
    private static final Map<String, UnaryOperator<String>> VALIDADORES = Map.ofEntries(
            Map.entry("cleanup.policy", ReglasConfigTopico::politicaLimpieza),
            Map.entry("retention.ms", v -> entero("retention.ms", v, -1, Long.MAX_VALUE)),
            Map.entry("retention.bytes", v -> entero("retention.bytes", v, -1, Long.MAX_VALUE)),
            Map.entry("segment.ms", v -> entero("segment.ms", v, 1, Long.MAX_VALUE)),
            Map.entry("segment.bytes", v -> entero("segment.bytes", v, 14, Integer.MAX_VALUE)),
            Map.entry("delete.retention.ms", v -> entero("delete.retention.ms", v, 0, Long.MAX_VALUE)),
            Map.entry("min.compaction.lag.ms", v -> entero("min.compaction.lag.ms", v, 0, Long.MAX_VALUE)),
            Map.entry("max.compaction.lag.ms", v -> entero("max.compaction.lag.ms", v, 1, Long.MAX_VALUE)),
            Map.entry("min.cleanable.dirty.ratio", ReglasConfigTopico::proporcion),
            Map.entry("min.insync.replicas", v -> entero("min.insync.replicas", v, 1, Integer.MAX_VALUE)),
            Map.entry("max.message.bytes", v -> entero("max.message.bytes", v, 0, Integer.MAX_VALUE)),
            Map.entry("compression.type", v -> deLista("compression.type", v.trim().toLowerCase(), COMPRESIONES)),
            Map.entry("message.timestamp.type", v -> deLista("message.timestamp.type", v.trim(), TIPOS_TIMESTAMP)));

    private ReglasConfigTopico() {
    }

    public static Set<String> clavesPermitidas() {
        return new TreeSet<>(VALIDADORES.keySet());
    }

    /**
     * Valida y normaliza las configs. Con {@code admiteNulos} (PATCH), un valor null significa
     * "volver al valor por defecto" y se conserva tal cual; en el alta, un null es un error.
     */
    public static Map<String, String> validar(Map<String, String> configs, boolean admiteNulos) {
        Map<String, String> normalizadas = new LinkedHashMap<>();
        if (configs == null) {
            return normalizadas;
        }
        List<String> desconocidas = configs.keySet().stream()
                .filter(clave -> clave == null || !VALIDADORES.containsKey(clave))
                .map(String::valueOf)
                .sorted()
                .toList();
        if (!desconocidas.isEmpty()) {
            throw new SolicitudInvalidaException("Configuración no permitida: " + String.join(", ", desconocidas)
                    + " (claves permitidas: " + String.join(", ", clavesPermitidas()) + ")");
        }
        configs.forEach((clave, valor) -> {
            if (valor == null) {
                if (!admiteNulos) {
                    throw new SolicitudInvalidaException(clave + ": el valor es obligatorio");
                }
                normalizadas.put(clave, null);
            } else if (valor.isBlank()) {
                throw new SolicitudInvalidaException(clave + ": el valor no puede estar vacío"
                        + (admiteNulos ? " (use null para volver al valor por defecto)" : ""));
            } else {
                normalizadas.put(clave, VALIDADORES.get(clave).apply(valor));
            }
        });
        return normalizadas;
    }

    private static String politicaLimpieza(String valor) {
        String normalizada = Arrays.stream(valor.split(","))
                .map(String::trim)
                .map(String::toLowerCase)
                .sorted()
                .distinct()
                .collect(Collectors.joining(","));
        if (!POLITICAS_LIMPIEZA.contains(normalizada)) {
            throw new SolicitudInvalidaException("cleanup.policy: valor no permitido '" + valor
                    + "' (valores válidos: delete, compact, compact,delete)");
        }
        return normalizada;
    }

    private static String entero(String clave, String valor, long minimo, long maximo) {
        long numero;
        try {
            numero = Long.parseLong(valor.trim());
        } catch (NumberFormatException e) {
            throw new SolicitudInvalidaException(clave + ": debe ser un número entero ('" + valor + "' no lo es)");
        }
        if (numero < minimo || numero > maximo) {
            throw new SolicitudInvalidaException(clave + ": debe estar entre " + minimo + " y " + maximo
                    + " (se recibió " + numero + ")");
        }
        return Long.toString(numero);
    }

    private static String proporcion(String valor) {
        double numero;
        try {
            numero = Double.parseDouble(valor.trim());
        } catch (NumberFormatException e) {
            throw new SolicitudInvalidaException("min.cleanable.dirty.ratio: debe ser un número entre 0 y 1");
        }
        if (Double.isNaN(numero) || numero < 0 || numero > 1) {
            throw new SolicitudInvalidaException("min.cleanable.dirty.ratio: debe estar entre 0 y 1 (se recibió " + valor + ")");
        }
        return valor.trim();
    }

    private static String deLista(String clave, String valor, Set<String> validos) {
        if (!validos.contains(valor)) {
            throw new SolicitudInvalidaException(clave + ": valor no permitido '" + valor
                    + "' (valores válidos: " + String.join(", ", new TreeSet<>(validos)) + ")");
        }
        return valor;
    }
}
