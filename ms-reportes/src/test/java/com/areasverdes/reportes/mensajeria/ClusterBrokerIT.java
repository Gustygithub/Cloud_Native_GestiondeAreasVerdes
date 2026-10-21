package com.areasverdes.reportes.mensajeria;

import com.areasverdes.reportes.config.RabbitNames;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.MessageBuilder;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Colas QUORUM contra un RabbitMQ REAL (el clúster de docker compose, o cualquier broker con las políticas de
 * rabbitmq/definitions.json). NO corre con "mvn test":
 *
 *   mvn test -Dtest=ClusterBrokerIT -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 *
 * Variables opcionales: {@code -Drabbit.it.mgmt-url=http://localhost:15672} (API de gestión), y
 * {@code -Drabbit.it.cluster=true} para exigir además 2 réplicas por cola (clúster de 2 nodos).
 *
 * El riesgo que cubre: en una cola quorum cada reencolado cuenta como una entrega y, al pasar el delivery-limit
 * (20 por defecto en RabbitMQ 4.x), el mensaje se descarta. DlqAdminService inspecciona la DLQ con
 * basicGet + basicNack(requeue=true), así que sin la política {@code delivery-limit: -1} de retencion-dlq un
 * mensaje desaparecería tras unas decenas de inspecciones del panel.
 */
@EnabledIfSystemProperty(named = "rabbit.it", matches = "true")
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:reportes_cluster_it;DB_CLOSE_DELAY=-1")
class ClusterBrokerIT {

    private static final String DLQ = RabbitNames.REPORTES_MANTENIMIENTO_DLQ;
    private static final int INSPECCIONES = 60; // bastante más que el delivery-limit por defecto (20)

    @MockBean private JwtDecoder jwtDecoder;

    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private AmqpAdmin amqpAdmin;
    @Autowired private DlqAdminService dlqAdminService;

    @BeforeEach
    void limpiar() {
        amqpAdmin.purgeQueue(DLQ);
        amqpAdmin.purgeQueue(RabbitNames.REPORTES_MANTENIMIENTO_QUEUE);
    }

    private long enDlq() throws InterruptedException {
        // En una cola quorum el contador de mensajes se actualiza con un pequeño retraso: se espera a que se estabilice.
        long ultimo = -1;
        for (int i = 0; i < 25; i++) {
            var info = amqpAdmin.getQueueInfo(DLQ);
            ultimo = info == null ? 0 : info.getMessageCount();
            if (ultimo > 0) {
                return ultimo;
            }
            Thread.sleep(200);
        }
        return ultimo;
    }

    @Test
    void unaDlqQuorumConservaElMensajeTrasMuchasMasDe25Inspecciones() throws Exception {
        Map<String, Object> xDeath = Map.of(
                "queue", RabbitNames.REPORTES_MANTENIMIENTO_QUEUE, "reason", "rejected", "count", 1L,
                "time", new Date(), "exchange", RabbitNames.MANTENIMIENTO_EXCHANGE,
                "routing-keys", List.of(RabbitNames.RK_MANTENIMIENTO_PROGRAMADO));
        var mensaje = MessageBuilder
                .withBody("{\"mantenimientoId\":0,\"areaVerdeId\":1,\"reporteIds\":[],\"estado\":\"PROGRAMADO\"}"
                        .getBytes(StandardCharsets.UTF_8))
                .setContentType(MessageProperties.CONTENT_TYPE_JSON)
                .setHeader("x-death", List.of(xDeath))
                .build();
        rabbitTemplate.send("", DLQ, mensaje); // directo a la DLQ
        assertThat(enDlq()).as("el mensaje llegó a la DLQ").isEqualTo(1);

        // Lo que hace el panel: DlqAdminService.listar = basicGet + basicNack(requeue=true), una y otra vez.
        for (int i = 1; i <= INSPECCIONES; i++) {
            List<MensajeDlq> vistos = dlqAdminService.listar(10, DLQ);
            assertThat(vistos).as("inspección #%d: el mensaje sigue en la DLQ (¿falta delivery-limit en la política?)", i)
                    .hasSize(1);
            assertThat(vistos.get(0).xDeath().get(0).queue()).isEqualTo(RabbitNames.REPORTES_MANTENIMIENTO_QUEUE);
        }

        assertThat(enDlq()).as("tras %d inspecciones sigue contado en la DLQ", INSPECCIONES).isEqualTo(1);
        // Y sigue siendo reprocesable (vuelve a su cola de origen y sale de la DLQ).
        assertThat(dlqAdminService.reprocesar(10, DLQ).reprocesados()).isEqualTo(1);
    }

    @Test
    void todasLasColasDeEsteServicioSonQuorum() throws Exception {
        JsonNode colas = consultarGestion("/api/queues/%2F");
        List<String> esperadas = List.of(
                RabbitNames.REPORTES_MANTENIMIENTO_QUEUE, RabbitNames.NOTIFICACIONES_COMPLETADO_QUEUE,
                RabbitNames.CUADRILLA_PODA_QUEUE, RabbitNames.AUDITORIA_REPORTES_QUEUE,
                RabbitNames.REPORTES_MANTENIMIENTO_DLQ, RabbitNames.NOTIFICACIONES_COMPLETADO_DLQ,
                RabbitNames.CUADRILLA_PODA_DLQ, RabbitNames.AUDITORIA_REPORTES_DLQ);

        List<String> encontradas = new ArrayList<>();
        for (JsonNode cola : colas) {
            String nombre = cola.get("name").asText();
            if (esperadas.contains(nombre)) {
                encontradas.add(nombre);
                assertThat(cola.get("type").asText()).as("tipo de %s", nombre).isEqualTo("quorum");
                if (Boolean.getBoolean("rabbit.it.cluster")) {
                    assertThat(cola.get("members")).as("réplicas de %s", nombre).hasSize(2);
                }
            }
        }
        assertThat(encontradas).containsExactlyInAnyOrderElementsOf(esperadas);
    }

    @Test
    void laPoliticaDeLasDlqQuitaElDeliveryLimitYConservaLaRetencion() throws Exception {
        JsonNode politicas = consultarGestion("/api/policies/%2F");
        JsonNode dlq = null;
        for (JsonNode p : politicas) {
            if (p.get("name").asText().equals("retencion-dlq")) {
                dlq = p.get("definition");
            }
        }
        assertThat(dlq).as("política retencion-dlq importada").isNotNull();
        assertThat(dlq.get("delivery-limit").asInt()).isEqualTo(-1);
        assertThat(dlq.get("message-ttl").asLong()).isEqualTo(604_800_000L);
        assertThat(dlq.get("max-length").asInt()).isEqualTo(1000);
    }

    private JsonNode consultarGestion(String ruta) throws Exception {
        String base = System.getProperty("rabbit.it.mgmt-url", "http://localhost:15672");
        String credenciales = System.getProperty("rabbit.it.mgmt-auth", "guest:guest");
        HttpRequest peticion = HttpRequest.newBuilder(URI.create(base + ruta))
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(credenciales.getBytes(StandardCharsets.UTF_8)))
                .build();
        HttpResponse<String> respuesta = HttpClient.newHttpClient().send(peticion, HttpResponse.BodyHandlers.ofString());
        assertThat(respuesta.statusCode()).as("API de gestión %s%s", base, ruta).isEqualTo(200);
        return new ObjectMapper().readTree(respuesta.body());
    }
}
