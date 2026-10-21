package com.areasverdes.reportes.mensajeria;

import java.util.List;

/** El parámetro {@code cola} no corresponde a ninguna DLQ administrada (→ HTTP 404). */
public class DlqNoEncontradaException extends RuntimeException {

    public DlqNoEncontradaException(String cola, List<String> validas) {
        super("DLQ desconocida: '" + cola + "'. Válidas: " + String.join(", ", validas)
                + " (también se acepta el nombre de la cola de origen)");
    }
}
