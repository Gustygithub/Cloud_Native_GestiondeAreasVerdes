package com.areasverdes.kafkaadmin.dto;

/** Reglas de validación compartidas por los DTOs de entrada y las path variables. */
public final class ReglasNombre {

    /**
     * Nombre de tópico válido para Kafka: letras, dígitos, '.', '_' y '-', de 1 a 249 caracteres,
     * y distinto de "." y ".." (Kafka los rechaza porque chocan con rutas del sistema de archivos).
     */
    public static final String PATRON_TOPICO = "^(?!\\.{1,2}$)[A-Za-z0-9._-]{1,249}$";
    public static final String MENSAJE_TOPICO =
            "solo admite letras, números, '.', '_' y '-' (entre 1 y 249 caracteres, distinto de '.' y '..')";

    /** Group id de un consumer group: mismas reglas que el nombre del tópico. */
    public static final String PATRON_GRUPO = PATRON_TOPICO;
    public static final String MENSAJE_GRUPO = MENSAJE_TOPICO;

    private ReglasNombre() {
    }
}
