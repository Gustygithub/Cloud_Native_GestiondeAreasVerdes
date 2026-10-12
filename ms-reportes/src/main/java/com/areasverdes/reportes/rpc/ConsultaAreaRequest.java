package com.areasverdes.reportes.rpc;

/** Solicitud RPC a ms-areas: ¿existe esta área y se le pueden crear reportes? */
public record ConsultaAreaRequest(Long areaVerdeId) {
}
