package com.areasverdes.rabbitadmin.service;

import com.areasverdes.rabbitadmin.ErroresDeBroker;
import com.areasverdes.rabbitadmin.config.ManagementProperties;
import com.areasverdes.rabbitadmin.config.RabbitAdminProperties;
import com.areasverdes.rabbitadmin.dto.BindingRequest;
import com.areasverdes.rabbitadmin.dto.BindingResponse;
import com.areasverdes.rabbitadmin.dto.ExchangeRequest;
import com.areasverdes.rabbitadmin.dto.ExchangeResponse;
import com.areasverdes.rabbitadmin.dto.QueueRequest;
import com.areasverdes.rabbitadmin.dto.QueueResponse;
import com.areasverdes.rabbitadmin.dto.TipoCola;
import com.areasverdes.rabbitadmin.dto.TipoExchange;
import com.areasverdes.rabbitadmin.exception.BrokerNoDisponibleException;
import com.areasverdes.rabbitadmin.exception.ConflictoRabbitException;
import com.areasverdes.rabbitadmin.exception.RecursoNoEncontradoException;
import com.areasverdes.rabbitadmin.exception.RecursoProtegidoException;
import com.areasverdes.rabbitadmin.exception.SolicitudInvalidaException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.Exchange;
import org.springframework.amqp.core.Queue;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.io.IOException;
import java.net.ConnectException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** AmqpAdmin mockeado (escrituras) + MockRestServiceServer en lugar de la HTTP API de gestión (lecturas). */
@ExtendWith(MockitoExtension.class)
class RabbitAdminServiceTest {

    private static final String GESTION = "http://gestion";

    @Mock
    private AmqpAdmin amqpAdmin;

    private MockRestServiceServer gestion;
    private RabbitAdminService servicio;

    @BeforeEach
    void setUp() {
        RestClient.Builder builder = RestClient.builder().baseUrl(GESTION);
        gestion = MockRestServiceServer.bindTo(builder).build();
        servicio = new RabbitAdminService(
                amqpAdmin,
                builder.build(),
                new RabbitAdminProperties(
                        List.of("amq."),
                        List.of("reportes.events", "reportes.mantenimiento.queue", "reportes.mantenimiento.queue.dlq")),
                new ManagementProperties(GESTION, "guest", "guest", "/", 5000));
    }

    private void gestionResponde(String ruta, String json) {
        gestion.expect(requestTo(GESTION + ruta)).andExpect(method(org.springframework.http.HttpMethod.GET))
                .andRespond(withSuccess(json, MediaType.APPLICATION_JSON));
    }

    private static QueueRequest cola(String nombre) {
        return new QueueRequest(nombre, null, null, null, null, null, null);
    }

    // ---------------------------------------------------------------- colas

    @Test
    void creaColaConTodosSusArgumentos() {
        QueueRequest solicitud = new QueueRequest("demo.queue", true, TipoCola.CLASSIC,
                "demo.dlx", "demo.dead", 60_000L, 500L);

        QueueResponse respuesta = servicio.crearCola(solicitud);

        ArgumentCaptor<Queue> captor = ArgumentCaptor.forClass(Queue.class);
        verify(amqpAdmin).declareQueue(captor.capture());
        Queue declarada = captor.getValue();
        assertThat(declarada.getName()).isEqualTo("demo.queue");
        assertThat(declarada.isDurable()).isTrue();
        assertThat(declarada.isExclusive()).isFalse();
        assertThat(declarada.isAutoDelete()).isFalse();
        assertThat(declarada.getArguments())
                .containsEntry("x-dead-letter-exchange", "demo.dlx")
                .containsEntry("x-dead-letter-routing-key", "demo.dead")
                .containsEntry("x-message-ttl", 60_000)
                .containsEntry("x-max-length", 500)
                .doesNotContainKey("x-queue-type");
        assertThat(respuesta.name()).isEqualTo("demo.queue");
        assertThat(respuesta.type()).isEqualTo("classic");
    }

    @Test
    void sinOpcionalesCreaUnaColaClassicDurableSinArgumentos() {
        servicio.crearCola(cola("simple.queue"));

        ArgumentCaptor<Queue> captor = ArgumentCaptor.forClass(Queue.class);
        verify(amqpAdmin).declareQueue(captor.capture());
        assertThat(captor.getValue().isDurable()).isTrue();
        assertThat(captor.getValue().getArguments()).isEmpty();
    }

    @Test
    void colaQuorumAgregaElTipoComoArgumento() {
        QueueResponse respuesta = servicio.crearCola(new QueueRequest("q.quorum", true, TipoCola.QUORUM, null, null, null, null));

        ArgumentCaptor<Queue> captor = ArgumentCaptor.forClass(Queue.class);
        verify(amqpAdmin).declareQueue(captor.capture());
        assertThat(captor.getValue().getArguments()).containsEntry("x-queue-type", "quorum");
        assertThat(respuesta.type()).isEqualTo("quorum");
    }

    @Test
    void colaQuorumNoDurableSeRechaza() {
        QueueRequest solicitud = new QueueRequest("q.quorum", false, TipoCola.QUORUM, null, null, null, null);

        assertThatThrownBy(() -> servicio.crearCola(solicitud))
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("quorum debe ser durable");
        verifyNoInteractions(amqpAdmin);
    }

    @Test
    void deadLetterRoutingKeySinExchangeSeRechaza() {
        QueueRequest solicitud = new QueueRequest("q.dlk", null, null, null, "clave", null, null);

        assertThatThrownBy(() -> servicio.crearCola(solicitud))
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("deadLetterRoutingKey requiere deadLetterExchange");
        verifyNoInteractions(amqpAdmin);
    }

    @Test
    void prefijoAmqEsInvalidoParaColasYExchanges() {
        assertThatThrownBy(() -> servicio.crearCola(cola("amq.mia")))
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("amq.");
        assertThatThrownBy(() -> servicio.crearExchange(new ExchangeRequest("amq.mio", TipoExchange.DIRECT, null)))
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("amq.");
        verifyNoInteractions(amqpAdmin);
    }

    @Test
    void noSePuedeCrearUnRecursoConNombreDeLaTopologiaProtegida() {
        assertThatThrownBy(() -> servicio.crearCola(cola("reportes.mantenimiento.queue")))
                .isInstanceOf(RecursoProtegidoException.class);
        verifyNoInteractions(amqpAdmin);
    }

    @Test
    void colaQueYaExisteConOtrosArgumentosEsConflicto() {
        doThrow(ErroresDeBroker.cierreDeCanal(406, "PRECONDITION_FAILED - inequivalent arg 'durable'"))
                .when(amqpAdmin).declareQueue(any(Queue.class));

        assertThatThrownBy(() -> servicio.crearCola(cola("demo.queue")))
                .isInstanceOf(ConflictoRabbitException.class)
                .hasMessageContaining("ya existe con otros argumentos")
                .hasMessageContaining("inequivalent arg 'durable'");
    }

    @Test
    void brokerCaidoSeTraduceA503() {
        doThrow(new AmqpConnectException(new ConnectException("Connection refused")))
                .when(amqpAdmin).declareQueue(any(Queue.class));

        assertThatThrownBy(() -> servicio.crearCola(cola("demo.queue")))
                .isInstanceOf(BrokerNoDisponibleException.class)
                .hasMessageContaining("no está disponible");
    }

    @Test
    void eliminaUnaColaRespetandoIfUnusedEIfEmpty() {
        gestionResponde("/api/queues/%2F/demo.queue", "{\"name\":\"demo.queue\"}");

        servicio.eliminarCola("demo.queue", true, false);

        verify(amqpAdmin).deleteQueue("demo.queue", true, false);
        gestion.verify();
    }

    @Test
    void eliminarColaProtegidaSeRechazaSinTocarElBroker() {
        assertThatThrownBy(() -> servicio.eliminarCola("reportes.mantenimiento.queue", false, false))
                .isInstanceOf(RecursoProtegidoException.class)
                .hasMessageContaining("reportes.mantenimiento.queue");
        // Las DLQ por cola también son parte de la topología.
        assertThatThrownBy(() -> servicio.eliminarCola("reportes.mantenimiento.queue.dlq", false, false))
                .isInstanceOf(RecursoProtegidoException.class);

        verify(amqpAdmin, never()).deleteQueue(any(String.class));
        verify(amqpAdmin, never()).deleteQueue(any(String.class), any(Boolean.class), any(Boolean.class));
        gestion.verify();
    }

    @Test
    void eliminarColaInexistenteEs404() {
        gestion.expect(requestTo(GESTION + "/api/queues/%2F/fantasma"))
                .andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> servicio.eliminarCola("fantasma", false, false))
                .isInstanceOf(RecursoNoEncontradoException.class)
                .hasMessageContaining("fantasma");
        verifyNoInteractions(amqpAdmin);
    }

    @Test
    void eliminarColaConConsumidoresYIfUnusedEsConflicto() {
        gestionResponde("/api/queues/%2F/demo.queue", "{\"name\":\"demo.queue\"}");
        doThrow(ErroresDeBroker.cierreDeCanal(406, "PRECONDITION_FAILED - queue 'demo.queue' in use"))
                .when(amqpAdmin).deleteQueue("demo.queue", true, false);

        assertThatThrownBy(() -> servicio.eliminarCola("demo.queue", true, false))
                .isInstanceOf(ConflictoRabbitException.class)
                .hasMessageContaining("tiene consumidores");
    }

    // ------------------------------------------------------------ exchanges

    @Test
    void creaExchangesDeLosCuatroTipos() {
        for (TipoExchange tipo : TipoExchange.values()) {
            ExchangeResponse respuesta = servicio.crearExchange(new ExchangeRequest("ex." + tipo.valor(), tipo, false));
            assertThat(respuesta.type()).isEqualTo(tipo.valor());
            assertThat(respuesta.durable()).isFalse();
        }

        ArgumentCaptor<Exchange> captor = ArgumentCaptor.forClass(Exchange.class);
        verify(amqpAdmin, org.mockito.Mockito.times(4)).declareExchange(captor.capture());
        assertThat(captor.getAllValues()).extracting(Exchange::getType)
                .containsExactly("direct", "topic", "fanout", "headers");
        assertThat(captor.getAllValues()).allMatch(e -> !e.isDurable());
    }

    @Test
    void eliminarExchangeProtegidoOReservadoSeRechaza() {
        assertThatThrownBy(() -> servicio.eliminarExchange("reportes.events")).isInstanceOf(RecursoProtegidoException.class);
        assertThatThrownBy(() -> servicio.eliminarExchange("amq.direct")).isInstanceOf(RecursoProtegidoException.class);

        verify(amqpAdmin, never()).deleteExchange(any());
    }

    @Test
    void eliminaUnExchangePropio() {
        gestionResponde("/api/exchanges/%2F/demo.exchange", "{\"name\":\"demo.exchange\",\"type\":\"topic\"}");

        servicio.eliminarExchange("demo.exchange");

        verify(amqpAdmin).deleteExchange("demo.exchange");
    }

    // ------------------------------------------------------------- bindings

    @Test
    void bindingEnExchangeDirectExigeRoutingKey() {
        gestionResponde("/api/queues/%2F/demo.queue", "{\"name\":\"demo.queue\"}");
        gestionResponde("/api/exchanges/%2F/demo.direct", "{\"name\":\"demo.direct\",\"type\":\"direct\"}");

        assertThatThrownBy(() -> servicio.crearBinding(new BindingRequest("demo.queue", "demo.direct", " ")))
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("routingKey es obligatoria")
                .hasMessageContaining("direct");
        verifyNoInteractions(amqpAdmin);
    }

    @Test
    void bindingEnExchangeFanoutNoNecesitaRoutingKey() {
        gestionResponde("/api/queues/%2F/demo.queue", "{\"name\":\"demo.queue\"}");
        gestionResponde("/api/exchanges/%2F/demo.fanout", "{\"name\":\"demo.fanout\",\"type\":\"fanout\"}");

        BindingResponse respuesta = servicio.crearBinding(new BindingRequest("demo.queue", "demo.fanout", null));

        ArgumentCaptor<Binding> captor = ArgumentCaptor.forClass(Binding.class);
        verify(amqpAdmin).declareBinding(captor.capture());
        assertThat(captor.getValue().getDestination()).isEqualTo("demo.queue");
        assertThat(captor.getValue().getExchange()).isEqualTo("demo.fanout");
        assertThat(captor.getValue().getRoutingKey()).isEmpty();
        assertThat(respuesta.routingKey()).isEmpty();
    }

    @Test
    void sePuedeAgregarUnBindingDeUnaColaPropiaAUnExchangeProtegido() {
        gestionResponde("/api/queues/%2F/demo.queue", "{\"name\":\"demo.queue\"}");
        gestionResponde("/api/exchanges/%2F/reportes.events", "{\"name\":\"reportes.events\",\"type\":\"topic\"}");

        BindingResponse respuesta = servicio.crearBinding(new BindingRequest("demo.queue", "reportes.events", "reporte.creado.*"));

        verify(amqpAdmin).declareBinding(any(Binding.class));
        assertThat(respuesta.protegido()).isFalse();
    }

    @Test
    void bindingConColaInexistenteEs404() {
        gestion.expect(requestTo(GESTION + "/api/queues/%2F/fantasma")).andRespond(withStatus(HttpStatus.NOT_FOUND));

        assertThatThrownBy(() -> servicio.crearBinding(new BindingRequest("fantasma", "demo.direct", "k")))
                .isInstanceOf(RecursoNoEncontradoException.class);
        verifyNoInteractions(amqpAdmin);
    }

    @Test
    void eliminarBindingDeUnaColaProtegidaSeRechaza() {
        assertThatThrownBy(() -> servicio.eliminarBinding("reportes.mantenimiento.queue", "areas.mantenimiento.exchange", "mantenimiento.programado"))
                .isInstanceOf(RecursoProtegidoException.class);

        verify(amqpAdmin, never()).removeBinding(any(Binding.class));
        gestion.verify();
    }

    @Test
    void eliminaUnBindingExistente() {
        gestionResponde("/api/queues/%2F/demo.queue/bindings", """
                [{"source":"","destination":"demo.queue","destination_type":"queue","routing_key":"demo.queue"},
                 {"source":"reportes.events","destination":"demo.queue","destination_type":"queue","routing_key":"reporte.#"}]""");

        servicio.eliminarBinding("demo.queue", "reportes.events", "reporte.#");

        ArgumentCaptor<Binding> captor = ArgumentCaptor.forClass(Binding.class);
        verify(amqpAdmin).removeBinding(captor.capture());
        assertThat(captor.getValue().getExchange()).isEqualTo("reportes.events");
        assertThat(captor.getValue().getRoutingKey()).isEqualTo("reporte.#");
    }

    @Test
    void eliminarUnBindingQueNoExisteEs404() {
        gestionResponde("/api/queues/%2F/demo.queue/bindings", "[]");

        assertThatThrownBy(() -> servicio.eliminarBinding("demo.queue", "reportes.events", "reporte.#"))
                .isInstanceOf(RecursoNoEncontradoException.class)
                .hasMessageContaining("No existe un binding");
        verify(amqpAdmin, never()).removeBinding(any(Binding.class));
    }

    // -------------------------------------------------------------- lecturas

    @Test
    void listaLasColasMarcandoLasProtegidas() {
        gestionResponde("/api/queues/%2F", """
                [{"name":"reportes.mantenimiento.queue","durable":true,"type":"classic","messages":3,"consumers":1,"state":"running","arguments":{"x-dead-letter-exchange":"areas.mantenimiento.dlx"}},
                 {"name":"demo.queue","durable":true,"type":"quorum","messages":0,"consumers":0,"state":"running","arguments":{"x-queue-type":"quorum"}}]""");

        List<QueueResponse> colas = servicio.listarColas();

        assertThat(colas).extracting(QueueResponse::name).containsExactly("reportes.mantenimiento.queue", "demo.queue");
        assertThat(colas).extracting(QueueResponse::protegida).containsExactly(true, false);
        assertThat(colas.get(0).messages()).isEqualTo(3);
        assertThat(colas.get(1).type()).isEqualTo("quorum");
    }

    @Test
    void listaLosExchangesSinElPorDefecto() {
        gestionResponde("/api/exchanges/%2F", """
                [{"name":"","type":"direct","durable":true},
                 {"name":"reportes.events","type":"topic","durable":true},
                 {"name":"amq.fanout","type":"fanout","durable":true}]""");

        List<ExchangeResponse> exchanges = servicio.listarExchanges();

        assertThat(exchanges).extracting(ExchangeResponse::name).containsExactly("reportes.events", "amq.fanout");
        assertThat(exchanges).extracting(ExchangeResponse::protegido).containsExactly(true, true);
    }

    @Test
    void listaLosBindingsIgnorandoElImplicitoDelExchangePorDefecto() {
        gestionResponde("/api/queues/%2F/demo.queue/bindings", """
                [{"source":"","destination":"demo.queue","destination_type":"queue","routing_key":"demo.queue"},
                 {"source":"reportes.events","destination":"demo.queue","destination_type":"queue","routing_key":"reporte.#"}]""");

        List<BindingResponse> bindings = servicio.listarBindings("demo.queue");

        assertThat(bindings).hasSize(1);
        assertThat(bindings.get(0).exchange()).isEqualTo("reportes.events");
        assertThat(bindings.get(0).routingKey()).isEqualTo("reporte.#");
    }

    @Test
    void sinFiltroListaTodosLosBindingsHaciaColas() {
        gestionResponde("/api/bindings/%2F", """
                [{"source":"a.exchange","destination":"x.queue","destination_type":"queue","routing_key":"k"},
                 {"source":"a.exchange","destination":"otro.exchange","destination_type":"exchange","routing_key":"k"}]""");

        assertThat(servicio.listarBindings(null)).extracting(BindingResponse::queue).containsExactly("x.queue");
    }

    @Test
    void laApiDeGestionRechazaLasCredenciales() {
        gestion.expect(requestTo(GESTION + "/api/queues/%2F")).andRespond(withStatus(HttpStatus.UNAUTHORIZED));

        assertThatThrownBy(() -> servicio.listarColas())
                .isInstanceOf(BrokerNoDisponibleException.class)
                .hasMessageContaining("credenciales");
    }

    @Test
    void laApiDeGestionCaidaEs503() {
        gestion.expect(requestTo(GESTION + "/api/queues/%2F"))
                .andRespond(withException(new IOException("Connection refused")));

        assertThatThrownBy(() -> servicio.listarColas())
                .isInstanceOf(BrokerNoDisponibleException.class)
                .hasMessageContaining("no responde");
    }
}
