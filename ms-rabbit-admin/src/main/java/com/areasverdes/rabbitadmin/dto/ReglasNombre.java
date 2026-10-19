package com.areasverdes.rabbitadmin.dto;

/** Reglas de validación compartidas por los DTOs de entrada. */
public final class ReglasNombre {

    /** Letras, dígitos, punto, guion y guion bajo; 1 a 255 caracteres. */
    public static final String PATRON_NOMBRE = "^[A-Za-z0-9._-]{1,255}$";
    public static final String MENSAJE_NOMBRE =
            "solo admite letras, números, '.', '_' y '-' (entre 1 y 255 caracteres)";

    /** Igual que el nombre, pero puede venir vacío (filtros opcionales por query param). */
    public static final String PATRON_NOMBRE_OPCIONAL = "^[A-Za-z0-9._-]{0,255}$";

    /** Routing key: además admite los comodines de topic ('*' una palabra, '#' cero o más); puede ir vacía. */
    public static final String PATRON_ROUTING_KEY = "^[A-Za-z0-9._*#-]{0,255}$";
    public static final String MENSAJE_ROUTING_KEY =
            "solo admite letras, números, '.', '_', '-', '*' y '#' (hasta 255 caracteres)";

    private ReglasNombre() {
    }
}
