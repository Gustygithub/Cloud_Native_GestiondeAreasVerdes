package com.areasverdes.reportes.client;

import com.areasverdes.reportes.rpc.AreaNoDisponibleException;
import com.areasverdes.reportes.rpc.ConsultaAreaRequest;
import com.areasverdes.reportes.rpc.ConsultaAreaResponse;
import jakarta.persistence.EntityNotFoundException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.ParameterizedTypeReference;

import java.net.ConnectException;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class AreasRpcClientTest {

    @Mock
    private RabbitTemplate rabbitTemplate;

    private AreasRpcClient client;

    @BeforeEach
    void setUp() {
        client = new AreasRpcClient(rabbitTemplate, Duration.ofMillis(3000));
    }

    @SuppressWarnings("unchecked")
    private void responder(ConsultaAreaResponse respuesta) {
        when(rabbitTemplate.convertSendAndReceiveAsType(anyString(), anyString(), any(Object.class),
                any(MessagePostProcessor.class), any(ParameterizedTypeReference.class))).thenReturn(respuesta);
    }

    @Test
    @SuppressWarnings("unchecked")
    void devuelveElAreaYEnviaLaSolicitudConCorrelationIdYExpiracion(CapturedOutput salida) {
        responder(new ConsultaAreaResponse(1L, true, "Plaza de Armas", "ACTIVA", true, false, null));

        AreaVerdeDto area = client.obtenerArea(1L);

        assertThat(area.id()).isEqualTo(1L);
        assertThat(area.nombre()).isEqualTo("Plaza de Armas");
        assertThat(area.estado()).isEqualTo("ACTIVA");

        ArgumentCaptor<MessagePostProcessor> mpp = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(rabbitTemplate).convertSendAndReceiveAsType(eq("areas.rpc.exchange"), eq("area.consultar"),
                eq(new ConsultaAreaRequest(1L)), mpp.capture(), any(ParameterizedTypeReference.class));
        Message enviado = mpp.getValue().postProcessMessage(new Message(new byte[0], new MessageProperties()));
        String correlationId = enviado.getMessageProperties().getCorrelationId();
        assertThat(correlationId).isNotBlank();
        assertThat(enviado.getMessageProperties().getExpiration()).isEqualTo("3000");

        assertThat(salida.getOut()).containsPattern(
                "\\[RPC\\] Consulta área #1 → respuesta en \\d+ ms \\(correlationId " + correlationId + "\\)");
    }

    @Test
    void siNoLlegaRespuestaATiempoLanzaServicioNoDisponible(CapturedOutput salida) {
        responder(null); // RabbitTemplate devuelve null al vencer el reply-timeout

        assertThatThrownBy(() -> client.obtenerArea(7L)).isInstanceOf(ServicioNoDisponibleException.class);
        assertThat(salida.getOut()).contains("[RPC] Timeout consultando área #7 tras 3000 ms");
    }

    @Test
    void areaInexistenteLanzaEntityNotFoundComoConHttp() {
        responder(new ConsultaAreaResponse(99L, false, null, null, false, false, "Área verde no encontrada: 99"));

        assertThatThrownBy(() -> client.obtenerArea(99L))
                .isInstanceOf(EntityNotFoundException.class)
                .hasMessage("Área verde no encontrada: 99");
    }

    @Test
    void unErrorInternoDeMsAreasEsServicioNoDisponible() {
        responder(new ConsultaAreaResponse(5L, false, null, null, false, true, "Error interno"));

        assertThatThrownBy(() -> client.obtenerArea(5L)).isInstanceOf(ServicioNoDisponibleException.class);
    }

    @Test
    void areaExistenteNoDisponibleLanzaAreaNoDisponible() {
        responder(new ConsultaAreaResponse(3L, true, "Jardín", "INACTIVA", false, false, "Área deshabilitada"));

        assertThatThrownBy(() -> client.obtenerArea(3L))
                .isInstanceOf(AreaNoDisponibleException.class)
                .hasMessage("Área deshabilitada");
    }

    @Test
    @SuppressWarnings("unchecked")
    void brokerCaidoEsServicioNoDisponible() {
        when(rabbitTemplate.convertSendAndReceiveAsType(anyString(), anyString(), any(Object.class),
                any(MessagePostProcessor.class), any(ParameterizedTypeReference.class)))
                .thenThrow(new AmqpConnectException(new ConnectException("Connection refused")));

        assertThatThrownBy(() -> client.obtenerArea(1L)).isInstanceOf(ServicioNoDisponibleException.class);
    }
}
