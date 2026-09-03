package com.areasverdes.reportes.client;

/** Vista mínima de un área verde tal como la expone ms-areas (para validar y tomar el nombre). */
public record AreaVerdeDto(Long id, String nombre, String ubicacion, String tipo, String estado) {
}
