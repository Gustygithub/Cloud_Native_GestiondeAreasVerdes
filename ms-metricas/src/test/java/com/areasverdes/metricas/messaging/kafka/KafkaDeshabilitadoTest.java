package com.areasverdes.metricas.messaging.kafka;

import com.areasverdes.metricas.exception.KafkaDeshabilitadoException;
import com.areasverdes.metricas.simulador.SimuladorEventosService;
import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.ApplicationContext;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Con app.kafka.habilitado=false el servicio arranca SIN broker (bootstrap a un puerto donde no hay nada):
 * no se registran listeners, no se declaran tópicos, no se lee el tópico compactado y el simulador rechaza
 * publicar con KafkaDeshabilitadoException.
 */
@SpringBootTest(properties = {
        "app.kafka.habilitado=false",
        "spring.kafka.bootstrap-servers=localhost:1",
        "security.jwt.issuer-uri=http://localhost/issuer-de-prueba"
})
class KafkaDeshabilitadoTest {

    @Autowired private ApplicationContext contexto;
    @Autowired private KafkaListenerEndpointRegistry registro;
    @Autowired private SimuladorEventosService simulador;
    @Autowired private SnapshotMetricasPublisher publicador;
    @MockBean private JwtDecoder jwtDecoder;

    @Test
    void arrancaSinListenersNiTopicosNiPublicaciones() {
        assertThat(contexto.getBeansOfType(ReporteEventosListener.class)).isEmpty();
        assertThat(contexto.getBeansOfType(MantenimientoEventosListener.class)).isEmpty();
        assertThat(contexto.getBeansOfType(DltListener.class)).isEmpty();
        assertThat(contexto.getBeansOfType(TablaSnapshotsMetricas.class)).isEmpty();
        assertThat(contexto.getBeansOfType(AsignacionParticiones.class)).isEmpty();
        assertThat(contexto.getBeansOfType(NewTopic.class)).isEmpty();
        assertThat(registro.getListenerContainers()).isEmpty();

        assertThatThrownBy(() -> simulador.iniciar(10, 5)).isInstanceOf(KafkaDeshabilitadoException.class);
        assertThatThrownBy(() -> simulador.publicarInvalido("json")).isInstanceOf(KafkaDeshabilitadoException.class);
        // El publicador de snapshots omite (no intenta conectarse al broker).
        publicador.publicarPendientes();
    }
}
