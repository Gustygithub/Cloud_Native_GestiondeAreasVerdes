package com.areasverdes.areas.service;

import com.areasverdes.areas.config.RabbitNames;
import com.areasverdes.areas.entity.AreaVerde;
import com.areasverdes.areas.event.ReporteEvent;
import com.areasverdes.areas.event.ReporteEventListener;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import com.areasverdes.areas.repository.ReportePendienteRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.AcknowledgeMode;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.AbstractMessageListenerContainer;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;

/**
 * Contexto completo con H2 propia y SIN broker: el listener real contra la base real.
 * Cada test usa reporteIds distintos porque el contexto (y la base) se comparten entre tests.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:areas_pubsub;DB_CLOSE_DELAY=-1")
@ExtendWith(OutputCaptureExtension.class)
class ReportesPendientesIntegrationTest {

    @MockBean private RabbitTemplate rabbitTemplate;
    @MockBean private JwtDecoder jwtDecoder;

    @Autowired private ReporteEventListener listener;
    @Autowired private AreaVerdeRepository areaVerdeRepository;
    @Autowired private ReportePendienteRepository reportePendienteRepository;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private List<Queue> colas;
    @Autowired private List<Binding> bindings;
    @Autowired private RabbitListenerEndpointRegistry registry;

    private static ReporteEvent evento(long reporteId, long areaId, String estado) {
        return new ReporteEvent(reporteId, areaId, "Área de prueba", "PODA", estado, "ana@example.com", Instant.now());
    }

    /** Canal simulado: el listener confirma a mano (basicAck) y acá no hay broker. */
    private final Channel channel = mock(Channel.class);

    private void creado(long reporteId, long areaId) {
        entregar(evento(reporteId, areaId, "PENDIENTE"), "reporte.creado.poda");
    }

    private void resuelto(long reporteId, long areaId) {
        entregar(evento(reporteId, areaId, "RESUELTO"), "reporte.resuelto.poda");
    }

    private void entregar(ReporteEvent evento, String routingKey) {
        try {
            listener.alRecibirEventoDeReporte(evento, channel, 1L, routingKey);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Lo que devuelve GET /api/areas-verdes: el @Formula calculado al leer. */
    private int pendientes(long areaId) {
        return areaVerdeRepository.findById(areaId).orElseThrow().getReportesPendientes();
    }

    @Test
    void elMismoEventoCreadoEntregadoDosVecesCuentaUno(CapturedOutput salida) {
        int antes = pendientes(1L);

        creado(101, 1);
        creado(101, 1); // reentrega (at-least-once)

        assertThat(pendientes(1L)).isEqualTo(antes + 1);
        assertThat(reportePendienteRepository.existsByReporteId(101L)).isTrue();
        assertThat(salida.getOut()).contains("[PUB/SUB] Evento duplicado ignorado (reporte #101)");
    }

    @Test
    void creadoSeguidoDeResueltoDejaCero() {
        creado(201, 2);
        assertThat(pendientes(2L)).isEqualTo(1);

        resuelto(201, 2);

        assertThat(pendientes(2L)).isZero();
        assertThat(reportePendienteRepository.existsByReporteId(201L)).isFalse();
    }

    @Test
    void unResueltoSinCreadoPrevioNoFallaNiCambiaNada(CapturedOutput salida) {
        int antes = pendientes(3L);

        assertThatCode(() -> resuelto(301, 3)).doesNotThrowAnyException();
        assertThatCode(() -> resuelto(301, 3)).doesNotThrowAnyException(); // y reentregado tampoco

        assertThat(pendientes(3L)).isEqualTo(antes);
        assertThat(salida.getOut()).contains("[PUB/SUB] Resolución ignorada: el reporte #301 no estaba pendiente");
    }

    @Test
    void elConteoEsPorArea() {
        int area1 = pendientes(1L);
        int area3 = pendientes(3L);

        creado(401, 1);
        creado(402, 1);
        creado(403, 3);

        assertThat(pendientes(1L)).isEqualTo(area1 + 2);
        assertThat(pendientes(3L)).isEqualTo(area3 + 1);
    }

    @Test
    void guardarElAreaNoTocaElConteoPorqueSeCalculaAlLeer() {
        AreaVerde copiaVieja = areaVerdeRepository.findById(2L).orElseThrow();
        creado(501, 2); // llega un evento entre la lectura y el guardado
        copiaVieja.setUbicacion("Ubicación editada");
        areaVerdeRepository.save(copiaVieja);

        assertThat(reportePendienteRepository.existsByReporteId(501L)).isTrue();
        assertThat(pendientes(2L)).isEqualTo((int) reportePendienteRepository.countByAreaVerdeId(2L));
    }

    @Test
    void laApiExponeElConteoPeroNoDejaEscribirlo() throws Exception {
        creado(601, 1);
        AreaVerde area = areaVerdeRepository.findById(1L).orElseThrow();
        assertThat(objectMapper.writeValueAsString(area))
                .contains("\"reportesPendientes\":" + reportePendienteRepository.countByAreaVerdeId(1L));

        AreaVerde recibida = objectMapper.readValue(
                "{\"nombre\":\"X\",\"ubicacion\":\"Y\",\"tipo\":\"PLAZA\",\"estado\":\"ACTIVA\",\"reportesPendientes\":99}",
                AreaVerde.class);
        assertThat(recibida.getReportesPendientes()).isZero();
    }

    @Test
    void elListenerDeTrabajoConfirmaEnManualYElServidorRpcSigueEnAuto() {
        Map<String, AcknowledgeMode> modos = new HashMap<>();
        registry.getListenerContainers().forEach(c -> {
            AbstractMessageListenerContainer container = (AbstractMessageListenerContainer) c;
            for (String cola : container.getQueueNames()) {
                modos.put(cola, container.getAcknowledgeMode());
            }
        });

        assertThat(modos).containsEntry(RabbitNames.AREAS_REPORTES_QUEUE, AcknowledgeMode.MANUAL)
                // El RPC devuelve la respuesta al volver el método: en MANUAL no se confirmaría solo.
                .containsEntry(RabbitNames.AREAS_CONSULTA_QUEUE, AcknowledgeMode.AUTO);
    }

    @Test
    void laColaTieneDeadLetterYDosBindingsCreadoYResuelto() {
        Queue cola = colas.stream().filter(q -> q.getName().equals(RabbitNames.AREAS_REPORTES_QUEUE)).findFirst().orElseThrow();
        assertThat(cola.isDurable()).isTrue();
        assertThat(cola.getArguments())
                .containsEntry("x-dead-letter-exchange", "areas.mantenimiento.dlx")
                // Dead letter hacia SU propia DLQ: la routing key es el nombre de esa DLQ.
                .containsEntry("x-dead-letter-routing-key", "areas.reportes.queue.dlq");

        List<Binding> deLaCola = bindings.stream()
                .filter(b -> b.getDestination().equals(RabbitNames.AREAS_REPORTES_QUEUE)).toList();
        assertThat(deLaCola).allSatisfy(b -> assertThat(b.getExchange()).isEqualTo("reportes.events"));
        // Deben coincidir con los que usa TopicBindingsTest en ms-reportes.
        assertThat(deLaCola).extracting(Binding::getRoutingKey)
                .containsExactlyInAnyOrder("reporte.creado.*", "reporte.resuelto.*");
    }

    @Test
    void laColaDeclaraSuPropiaDlqEnlazadaAlDlxConSuNombreComoRoutingKey() {
        Queue dlq = colas.stream().filter(q -> q.getName().equals(RabbitNames.AREAS_REPORTES_DLQ)).findFirst().orElseThrow();
        assertThat(dlq.getName()).isEqualTo("areas.reportes.queue.dlq");
        assertThat(dlq.isDurable()).isTrue();
        // Solo el tipo quorum: la retención sale de las políticas del broker.
        assertThat(dlq.getArguments()).containsOnlyKeys("x-queue-type").containsEntry("x-queue-type", "quorum");

        assertThat(bindings).filteredOn(b -> b.getDestination().equals(RabbitNames.AREAS_REPORTES_DLQ))
                .singleElement()
                .satisfies(b -> {
                    assertThat(b.getExchange()).isEqualTo("areas.mantenimiento.dlx");
                    assertThat(b.getRoutingKey()).isEqualTo("areas.reportes.queue.dlq");
                });
        // El servidor RPC sigue SIN dead-letter (sus errores se responden, no se encolan) y también es quorum.
        Queue rpc = colas.stream().filter(q -> q.getName().equals(RabbitNames.AREAS_CONSULTA_QUEUE)).findFirst().orElseThrow();
        assertThat(rpc.getArguments()).doesNotContainKey("x-dead-letter-exchange").containsEntry("x-queue-type", "quorum");
        assertThat(colas).allSatisfy(q -> assertThat(q.getArguments()).containsEntry("x-queue-type", "quorum"));
    }
}
