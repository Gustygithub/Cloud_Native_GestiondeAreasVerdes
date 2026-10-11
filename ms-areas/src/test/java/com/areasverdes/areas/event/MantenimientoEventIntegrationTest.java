package com.areasverdes.areas.event;

import com.areasverdes.areas.dto.MantenimientoRequest;
import com.areasverdes.areas.entity.EstadoMantenimiento;
import com.areasverdes.areas.entity.Mantenimiento;
import com.areasverdes.areas.outbox.EstadoOutbox;
import com.areasverdes.areas.outbox.OutboxEvento;
import com.areasverdes.areas.outbox.OutboxEventoRepository;
import com.areasverdes.areas.outbox.OutboxRelay;
import com.areasverdes.areas.outbox.OutboxService;
import com.areasverdes.areas.repository.MantenimientoRepository;
import com.areasverdes.areas.service.AreaEnMantenimientoException;
import com.areasverdes.areas.service.MantenimientoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.transaction.IllegalTransactionStateException;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Contexto completo (H2 + transacciones reales) SIN broker: el evento se guarda en el outbox en la
 * misma transacción que el mantenimiento y el relay lo publica después. RabbitTemplate es un mock
 * que confirma (ack) cada envío.
 */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:areas_outbox;DB_CLOSE_DELAY=-1")
class MantenimientoEventIntegrationTest {

    @MockBean private RabbitTemplate rabbitTemplate;
    @MockBean private JwtDecoder jwtDecoder;

    @Autowired private MantenimientoService mantenimientoService;
    @Autowired private MantenimientoRepository mantenimientoRepository;
    @Autowired private OutboxEventoRepository outboxRepository;
    @Autowired private OutboxRelay relay;
    @Autowired private OutboxService outboxService;

    @BeforeEach
    void brokerConfirmaTodo() {
        outboxRepository.deleteAll();
        doAnswer(inv -> {
            CorrelationData cd = inv.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));
    }

    private static MantenimientoRequest request(long areaId, List<Long> reporteIds) {
        MantenimientoRequest request = new MantenimientoRequest();
        request.setAreaVerdeId(areaId);
        request.setFechaProgramada(LocalDate.now().plusDays(2));
        request.setReporteIds(reporteIds);
        return request;
    }

    @Test
    void programarGuardaElEventoEnElOutboxYElRelayLoEnviaConElAckDelBroker() {
        Mantenimiento m = mantenimientoService.programarMantenimiento(request(1L, List.of(1L, 2L)));

        // Tras el commit: el evento está en el outbox, PENDIENTE (todavía no se publicó nada).
        List<OutboxEvento> eventos = outboxRepository.findAll();
        assertThat(eventos).singleElement().satisfies(e -> {
            assertThat(e.getEstado()).isEqualTo(EstadoOutbox.PENDIENTE);
            assertThat(e.getExchange()).isEqualTo("areas.mantenimiento.exchange");
            assertThat(e.getRoutingKey()).isEqualTo("mantenimiento.programado");
            assertThat(e.getAgregado()).isEqualTo("mantenimiento:" + m.getId());
            assertThat(e.getPayload()).contains("\"estado\":\"PROGRAMADO\"").doesNotContain("routingKey");
        });
        verify(rabbitTemplate, never()).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        relay.procesar();

        ArgumentCaptor<Message> mensaje = ArgumentCaptor.forClass(Message.class);
        verify(rabbitTemplate).send(eq("areas.mantenimiento.exchange"), eq("mantenimiento.programado"),
                mensaje.capture(), any(CorrelationData.class));
        assertThat(new String(mensaje.getValue().getBody(), StandardCharsets.UTF_8)).contains("\"mantenimientoId\":" + m.getId());
        assertThat(mensaje.getValue().getMessageProperties().getContentType()).isEqualTo("application/json");
        assertThat(outboxRepository.findAll()).singleElement()
                .satisfies(e -> assertThat(e.getEstado()).isEqualTo(EstadoOutbox.ENVIADO));
    }

    @Test
    void completarTambienPasaPorElOutbox() {
        Mantenimiento m = mantenimientoService.programarMantenimiento(request(2L, List.of(3L)));
        mantenimientoService.actualizarEstado(m.getId(), EstadoMantenimiento.COMPLETADO);

        assertThat(outboxRepository.findAll()).extracting(OutboxEvento::getRoutingKey)
                .containsExactly("mantenimiento.programado", "mantenimiento.completado");
    }

    @Test
    void siLaTransaccionFallaNoQuedaNingunEventoEnElOutbox() {
        mantenimientoService.programarMantenimiento(request(3L, List.of(4L)));
        long antes = mantenimientoRepository.count();

        // El área 3 ya está EN_MANTENIMIENTO → excepción → rollback: ni mantenimiento ni evento.
        assertThatThrownBy(() -> mantenimientoService.programarMantenimiento(request(3L, List.of(5L))))
                .isInstanceOf(AreaEnMantenimientoException.class);

        assertThat(mantenimientoRepository.count()).isEqualTo(antes);
        assertThat(outboxRepository.findAll()).hasSize(1); // solo el del primer mantenimiento
    }

    @Test
    void registrarFueraDeUnaTransaccionFalla() {
        // MANDATORY: un evento solo puede guardarse junto con el cambio de datos que lo origina.
        assertThatThrownBy(() -> outboxService.registrar("ex", "rk", "evento", "agg:1"))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(outboxRepository.count()).isZero();
    }
}
