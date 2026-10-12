package com.areasverdes.reportes.client;

import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Request/Reply contra un RabbitMQ REAL. No corre con "mvn test". Necesita el broker
 * (docker compose up -d) y, según el escenario, ms-areas levantado o detenido:
 *
 *   # ms-areas LEVANTADO
 *   mvn test -Dtest='AreasRpcBrokerIT#conMsAreas*' -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 *   # ms-areas DETENIDO
 *   mvn test -Dtest='AreasRpcBrokerIT#sinMsAreas*' -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 */
@EnabledIfSystemProperty(named = "rabbit.it", matches = "true")
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:reportes_rpc_it;DB_CLOSE_DELAY=-1")
class AreasRpcBrokerIT {

    @MockBean
    private JwtDecoder jwtDecoder;

    @Autowired
    private AreasRpcClient client;

    @Test
    void conMsAreasLevantadoRespondeElAreaYRechazaLaInexistente() {
        AreaVerdeDto area = client.obtenerArea(1L);
        System.out.println("[IT] Respuesta RPC: " + area);
        assertThat(area.id()).isEqualTo(1L);
        assertThat(area.nombre()).isNotBlank();

        assertThatThrownBy(() -> client.obtenerArea(9_999L)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void sinMsAreasDaTimeoutYServicioNoDisponibleTrasElReplyTimeout() {
        long inicio = System.currentTimeMillis();

        assertThatThrownBy(() -> client.obtenerArea(1L)).isInstanceOf(ServicioNoDisponibleException.class);

        long ms = System.currentTimeMillis() - inicio;
        System.out.println("[IT] Timeout tras " + ms + " ms");
        assertThat(ms).isBetween(2_900L, 4_500L);
    }
}
