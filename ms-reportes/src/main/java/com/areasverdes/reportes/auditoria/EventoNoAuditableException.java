package com.areasverdes.reportes.auditoria;

/**
 * El evento pasó la validación del DTO pero la base de datos lo rechazó por una restricción
 * distinta del UNIQUE de event_id. Extiende IllegalArgumentException para que el
 * DefaultErrorHandler de Kafka la trate como NO reintentable y el mensaje vaya directo al DLT.
 */
public class EventoNoAuditableException extends IllegalArgumentException {

    public EventoNoAuditableException(String mensaje, Throwable causa) {
        super(mensaje, causa);
    }
}
