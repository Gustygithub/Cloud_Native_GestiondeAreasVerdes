package com.areasverdes.kafkaadmin.dto;

/** Una propiedad de un tópico de la plataforma que no coincide con el contrato (esperado vs. actual). */
public record DiferenciaContratoResponse(String propiedad, String esperado, String actual) {
}
