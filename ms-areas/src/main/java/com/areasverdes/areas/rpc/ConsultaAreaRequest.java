package com.areasverdes.areas.rpc;

/** Solicitud RPC de ms-reportes: ¿existe esta área y se le pueden crear reportes? */
public record ConsultaAreaRequest(Long areaVerdeId) {
}
