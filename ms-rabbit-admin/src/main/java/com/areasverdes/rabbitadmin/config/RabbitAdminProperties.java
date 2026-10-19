package com.areasverdes.rabbitadmin.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Set;

/**
 * Reglas del administrador ({@code rabbit-admin.*} en application.yml): qué recursos son de la
 * topología de la demo (protegidos) y qué prefijos reserva RabbitMQ para sí mismo.
 */
@ConfigurationProperties(prefix = "rabbit-admin")
public record RabbitAdminProperties(List<String> prefijosReservados, List<String> protegidos) {

    public RabbitAdminProperties {
        prefijosReservados = prefijosReservados == null ? List.of() : List.copyOf(prefijosReservados);
        protegidos = protegidos == null ? List.of() : List.copyOf(protegidos);
    }

    public Set<String> protegidosComoConjunto() {
        return Set.copyOf(protegidos);
    }
}
