package com.areasverdes.rabbitadmin.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.amqp.RabbitProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.assertj.core.api.Assertions.assertThat;

/** Las variables de entorno cambian los nodos AMQP, el nodo de la API de gestión y las credenciales. */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = ConexionAlClusterConVariablesTest.Cfg.class, initializers = ConfigDataApplicationContextInitializer.class)
@TestPropertySource(properties = {
        "RABBITMQ_ADDRESSES=rabbit-a:5672,rabbit-b:5672",
        "RABBITMQ_MGMT_URL=http://localhost:15673",
        "RABBITMQ_USER=admin-propio",
        "RABBITMQ_PASSWORD=clave-propia"})
class ConexionAlClusterConVariablesTest {

    @Configuration
    @EnableConfigurationProperties({RabbitProperties.class, ManagementProperties.class})
    static class Cfg {
    }

    @Autowired private RabbitProperties rabbit;
    @Autowired private ManagementProperties gestion;

    @Test
    void lasVariablesDeEntornoCambianNodosApiDeGestionYCredenciales() {
        assertThat(rabbit.determineAddresses()).isEqualTo("rabbit-a:5672,rabbit-b:5672");
        assertThat(rabbit.determineUsername()).isEqualTo("admin-propio");
        assertThat(rabbit.determinePassword()).isEqualTo("clave-propia");
        // La API de gestión apunta al segundo nodo y hereda las credenciales de RABBITMQ_USER / RABBITMQ_PASSWORD.
        assertThat(gestion.url()).isEqualTo("http://localhost:15673");
        assertThat(gestion.user()).isEqualTo("admin-propio");
        assertThat(gestion.password()).isEqualTo("clave-propia");
    }
}
