package com.areasverdes.areas.rpc;

/**
 * Respuesta RPC a ConsultaAreaRequest. Copia propia del contrato en ms-reportes (no se comparten clases).
 *
 * @param existe                 false si el área no existe (el cliente responde 404, como con HTTP)
 * @param nombre                 snapshot que ms-reportes guarda en el reporte
 * @param estado                 ACTIVA / EN_MANTENIMIENTO / INACTIVA
 * @param disponibleParaReportes si se puede crear un reporte sobre esta área
 * @param errorInterno           true si ms-areas no pudo resolver la consulta (el cliente responde 503)
 * @param motivo                 explicación cuando no está disponible o hubo error; null si está todo bien
 */
public record ConsultaAreaResponse(
        Long areaVerdeId,
        boolean existe,
        String nombre,
        String estado,
        boolean disponibleParaReportes,
        boolean errorInterno,
        String motivo) {

    public static ConsultaAreaResponse inexistente(Long areaVerdeId) {
        return new ConsultaAreaResponse(areaVerdeId, false, null, null, false, false,
                "Área verde no encontrada: " + areaVerdeId);
    }

    public static ConsultaAreaResponse error(Long areaVerdeId, String motivo) {
        return new ConsultaAreaResponse(areaVerdeId, false, null, null, false, true, motivo);
    }
}
