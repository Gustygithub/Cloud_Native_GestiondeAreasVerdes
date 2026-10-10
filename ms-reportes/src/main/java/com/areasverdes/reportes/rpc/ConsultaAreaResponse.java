package com.areasverdes.reportes.rpc;

/**
 * Respuesta RPC de ms-areas. Copia propia del contrato (no se comparten clases): el converter la
 * deserializa por el tipo pedido en convertSendAndReceiveAsType (TypePrecedence.INFERRED).
 *
 * @param errorInterno ms-areas no pudo resolver la consulta → el cliente responde 503
 * @param motivo       explicación cuando no está disponible o hubo error
 */
public record ConsultaAreaResponse(
        Long areaVerdeId,
        boolean existe,
        String nombre,
        String estado,
        boolean disponibleParaReportes,
        boolean errorInterno,
        String motivo) {
}
