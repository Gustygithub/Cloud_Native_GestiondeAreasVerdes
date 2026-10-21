package com.areasverdes.rabbitadmin.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.amqp.RabbitProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lee el application.yml REAL: el canal AMQP usa la lista de los dos nodos del clúster (para reconectar al
 * otro si uno cae) y la API de gestión apunta a UN nodo (rabbit1 por defecto).
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = ConexionAlClusterPorDefectoTest.Cfg.class, initializers = ConfigDataApplicationContextInitializer.class)
class ConexionAlClusterPorDefectoTest {

    @Configuration
    @EnableConfigurationProperties({RabbitProperties.class, ManagementProperties.class})
    static class Cfg {
    }

    @Autowired private RabbitProperties rabbit;
    @Autowired private ManagementProperties gestion;

    @Test
    void usaLosDosNodosParaAmqpYElPrimeroParaLaApiDeGestion() {
        assertThat(rabbit.determineAddresses()).isEqualTo("localhost:5672,localhost:5673");
        assertThat(rabbit.determineUsername()).isEqualTo("guest");
        assertThat(gestion.url()).isEqualTo("http://localhost:15672");
        assertThat(gestion.user()).isEqualTo("guest");
    }
}
