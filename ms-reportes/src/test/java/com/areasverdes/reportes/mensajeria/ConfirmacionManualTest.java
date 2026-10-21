package com.areasverdes.reportes.mensajeria;

import com.rabbitmq.client.Channel;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.retry.context.RetryContextSupport;
import org.springframework.retry.support.RetrySynchronizationManager;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class ConfirmacionManualTest {

    private static final String COLA = "reportes.mantenimiento.queue";

    @Mock
    private Channel channel;

    private final ConfirmacionManual confirmacion = new ConfirmacionManual(3);

    @AfterEach
    void limpiarContextoDeRetry() {
        RetrySynchronizationManager.clear();
    }

    @Test
    void confirmarHaceBasicAckDeEseMensajeSinMultipleYLoRegistra(CapturedOutput salida) throws IOException {
        confirmacion.confirmar(channel, 5L, COLA);

        verify(channel).basicAck(5L, false);
        verify(channel, never()).basicNack(anyLong(), anyBoolean(), anyBoolean());
        assertThat(salida.getOut()).contains("[ACK] cola=" + COLA + " tag=5").contains("intento 1/3");
    }

    @Test
    void rechazarHaceBasicNackSinReencolarYRegistraElMotivoYLaDlq(CapturedOutput salida) throws IOException {
        confirmacion.rechazar(channel, 6L, COLA, "Estado de mantenimiento no soportado: CANCELADO");

        verify(channel).basicNack(6L, false, false);
        verify(channel, never()).basicAck(anyLong(), anyBoolean());
        assertThat(salida.getOut())
                .contains("[NACK] cola=" + COLA + " tag=6")
                .contains("Estado de mantenimiento no soportado: CANCELADO")
                .contains("DLQ");
    }

    @Test
    void unFalloRecuperableSoloSeRegistraYNoTocaElCanal(CapturedOutput salida) {
        confirmacion.registrarFalloRecuperable(COLA, 7L, new IllegalStateException("BD caída"));

        verifyNoInteractions(channel);
        assertThat(salida.getOut()).contains("[REINTENTO] cola=" + COLA + " tag=7 intento 1/3 falló (BD caída)")
                .contains("se reintentará");
    }

    @Test
    void elNumeroDeIntentoSaleDelContextoDeRetryYElUltimoLoAvisa(CapturedOutput salida) {
        RetryContextSupport contexto = new RetryContextSupport(null);
        RetrySynchronizationManager.register(contexto);

        contexto.registerThrowable(new RuntimeException("1"));
        confirmacion.registrarFalloRecuperable(COLA, 8L, new IllegalStateException("fallo 2"));
        contexto.registerThrowable(new RuntimeException("2"));
        confirmacion.registrarFalloRecuperable(COLA, 8L, new IllegalStateException("fallo 3"));

        assertThat(salida.getOut())
                .contains("intento 2/3 falló (fallo 2): se reintentará")
                .contains("intento 3/3 falló (fallo 3): fue el último");
    }
}
