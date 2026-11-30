package com.areasverdes.areas.event;

import com.areasverdes.areas.config.RabbitNames;
import com.areasverdes.areas.service.ReportesPendientesService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.listener.RabbitListenerEndpointRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Instant;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

/**
 * Verifica contra un RabbitMQ REAL que el acknowledge-mode MANUAL de areas.reportes.queue cumple lo que
 * promete (ver el IT equivalente de ms-reportes): ACK al terminar bien, un único NACK sin reintentos ante
 * un error no recuperable, y exactamente 3 intentos antes de la DLQ ante uno recuperable. En todos los
 * casos, al detener los consumidores la cola de origen queda en 0 (nada "unacked").
 *
 * NO corre con "mvn test". Con un broker en localhost:5672 (o el de RABBITMQ_URL):
 *
 *   mvn test -Dtest=ConfirmacionManualBrokerIT -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 *
 * Arranca los listeners y usa las colas reales: no correrlo con ms-areas levantado a la vez.
 */
@EnabledIfSystemProperty(named = "rabbit.it", matches = "true")
@SpringBootTest(properties = {
        "spring.rabbitmq.listener.simple.auto-startup=true",
        "spring.datasource.url=jdbc:h2:mem:areas_ack_it;DB_CLOSE_DELAY=-1"})
@ExtendWith(OutputCaptureExtension.class)
class ConfirmacionManualBrokerIT {

    private static final String COLA = RabbitNames.AREAS_REPORTES_QUEUE;
    private static final String DLQ = RabbitNames.AREAS_REPORTES_DLQ;

    @MockBean private JwtDecoder jwtDecoder;
    /** Spy: el servicio real, salvo en el reporte cuyo procesamiento se hace fallar a propósito. */
    @SpyBean private ReportesPendientesService reportesPendientesService;

    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private AmqpAdmin amqpAdmin;
    @Autowired private RabbitListenerEndpointRegistry registry;

    @BeforeEach
    void limpiar() {
        amqpAdmin.purgeQueue(COLA);
        amqpAdmin.purgeQueue(DLQ);
    }

    @AfterEach
    void dejarLosConsumidoresArrancados() {
        registry.start();
    }

    private long mensajes(String cola) {
        QueueInformation info = amqpAdmin.getQueueInfo(cola);
        return info == null ? 0 : info.getMessageCount();
    }

    private void publicarCreado(long reporteId, long areaId) {
        rabbitTemplate.convertAndSend(RabbitNames.REPORTES_EVENTS_EXCHANGE, "reporte.creado.poda",
                new ReporteEvent(reporteId, areaId, "Área de prueba", "PODA", "PENDIENTE", "ana@example.com", Instant.now()));
    }

    private void detenerConsumidores() throws InterruptedException {
        registry.stop();
        esperar(() -> registry.getListenerContainers().stream().noneMatch(c -> c.isRunning()), 10_000);
        Thread.sleep(500); // el broker reencola lo que quedara sin ack al cerrarse el canal
    }

    private static int ocurrencias(String texto, String buscado) {
        return texto.split(java.util.regex.Pattern.quote(buscado), -1).length - 1;
    }

    private static void esperar(BooleanSupplier condicion, long timeoutMs) throws InterruptedException {
        long fin = System.currentTimeMillis() + timeoutMs;
        while (!condicion.getAsBoolean()) {
            if (System.currentTimeMillis() > fin) {
                throw new AssertionError("Timeout esperando la condición");
            }
            Thread.sleep(200);
        }
    }

    @Test
    void unEventoProcesadoBienSeConfirmaYNoQuedaSinAck(CapturedOutput salida) throws Exception {
        publicarCreado(7001, 1);
        esperar(() -> salida.getOut().contains("[ACK] cola=" + COLA), 10_000);

        detenerConsumidores();

        assertThat(mensajes(COLA)).isZero();
        assertThat(mensajes(DLQ)).isZero();
        assertThat(ocurrencias(salida.getOut(), "[ACK] cola=" + COLA)).isEqualTo(1);
        assertThat(salida.getOut()).doesNotContain("[NACK]").doesNotContain("[REINTENTO]");
    }

    @Test
    void unAreaInexistenteHaceNackUnaSolaVezSinReintentosYVaALaDlq(CapturedOutput salida) throws Exception {
        publicarCreado(7002, 9999); // el área 9999 no existe: reintentar no lo arregla

        esperar(() -> mensajes(DLQ) == 1, 10_000);
        detenerConsumidores();

        assertThat(mensajes(COLA)).isZero();
        assertThat(mensajes(DLQ)).isEqualTo(1);
        assertThat(ocurrencias(salida.getOut(), "[NACK] cola=" + COLA)).isEqualTo(1);
        assertThat(salida.getOut()).doesNotContain("[REINTENTO]").doesNotContain("[ACK] cola=" + COLA);
    }

    @Test
    void unErrorRecuperableSeIntentaExactamenteTresVecesYVaALaDlqSinDejarNadaSinAck(CapturedOutput salida) throws Exception {
        doThrow(new IllegalStateException("BD caída")).when(reportesPendientesService).registrarCreado(eq(7003L), any());
        publicarCreado(7003, 1);

        esperar(() -> mensajes(DLQ) == 1, 20_000);
        detenerConsumidores();

        assertThat(mensajes(COLA)).as("sin mensajes sin ack en la cola de origen").isZero();
        assertThat(mensajes(DLQ)).isEqualTo(1);
        String log = salida.getOut();
        assertThat(ocurrencias(log, "[REINTENTO] cola=" + COLA)).isEqualTo(3);
        assertThat(log).contains("intento 1/3 falló").contains("intento 2/3 falló").contains("intento 3/3 falló");
        assertThat(ocurrencias(log, "[DLQ] cola=" + COLA)).isEqualTo(1);
        assertThat(log).doesNotContain("[ACK] cola=" + COLA).doesNotContain("[NACK] cola=" + COLA);
    }
}
