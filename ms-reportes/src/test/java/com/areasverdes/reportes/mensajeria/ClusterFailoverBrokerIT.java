package com.areasverdes.reportes.mensajeria;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.connection.Connection;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * El cliente recibe la lista de nodos y reconecta al otro si uno no responde: acá la lista empieza con una
 * dirección MUERTA (localhost:1) seguida del broker real, y la conexión se establece igual.
 *
 *   mvn test -Dtest=ClusterFailoverBrokerIT -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 *
 * El broker real se toma de RABBITMQ_ADDRESSES o RABBITMQ_URL (como la aplicación) o, por defecto, localhost:5672.
 */
@EnabledIfSystemProperty(named = "rabbit.it", matches = "true")
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:reportes_failover_it;DB_CLOSE_DELAY=-1")
class ClusterFailoverBrokerIT {

    @DynamicPropertySource
    static void primeraDireccionMuerta(DynamicPropertyRegistry registry) {
        String real = System.getenv("RABBITMQ_ADDRESSES");
        if (real == null || real.isBlank()) {
            real = System.getenv("RABBITMQ_URL");
        }
        if (real == null || real.isBlank()) {
            real = "localhost:5672";
        }
        String lista = "localhost:1," + real;
        registry.add("spring.rabbitmq.addresses", () -> lista);
    }

    @MockBean private JwtDecoder jwtDecoder;

    @Autowired private ConnectionFactory connectionFactory;
    @Autowired private AmqpAdmin amqpAdmin;

    @Test
    void conectaAlSegundoNodoCuandoElPrimeroNoResponde() throws Exception {
        try (Connection conexion = connectionFactory.createConnection()) {
            assertThat(conexion.isOpen()).isTrue();
            assertThat(conexion.getLocalPort()).isPositive();
        }
        // Y las operaciones de administración funcionan sobre esa conexión.
        assertThat(amqpAdmin.getQueueInfo("cola.que.no.existe.ni.existira")).isNull();
    }
}
