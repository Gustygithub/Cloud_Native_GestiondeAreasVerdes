package com.areasverdes.reportes.mensajeria;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.event.MantenimientoEvent;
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
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Instant;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica contra un RabbitMQ REAL que el acknowledge-mode MANUAL cumple lo que promete:
 *
 *   - nada queda "unacked": al detener los consumidores, los mensajes sin ack volverían a la cola; si la cola
 *     queda en 0 es que cada mensaje se confirmó (ACK) o se rechazó (NACK);
 *   - un error no recuperable se rechaza UNA vez (sin reintentos);
 *   - un error recuperable se intenta exactamente 3 veces (no 3 x N) y después va a la DLQ.
 *
 * NO corre con "mvn test". Con un broker en localhost:5672 (o el de RABBITMQ_URL):
 *
 *   mvn test -Dtest=ConfirmacionManualBrokerIT -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 *
 * Arranca los listeners y usa las colas reales: no correrlo con ms-reportes levantado a la vez.
 */
@EnabledIfSystemProperty(named = "rabbit.it", matches = "true")
@SpringBootTest(properties = "spring.rabbitmq.listener.simple.auto-startup=true")
@ExtendWith(OutputCaptureExtension.class)
class ConfirmacionManualBrokerIT {

    @MockBean
    private JwtDecoder jwtDecoder;

    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private AmqpAdmin amqpAdmin;
    @Autowired private SimuladorFalla simuladorFalla;
    @Autowired private RabbitListenerEndpointRegistry registry;
    @Autowired private DlqAdminService dlqAdminService;

    private static final String COLA = RabbitNames.REPORTES_MANTENIMIENTO_QUEUE;

    @BeforeEach
    void limpiar() {
        simuladorFalla.setActivo(false);
        for (String cola : List.of(COLA, RabbitNames.NOTIFICACIONES_COMPLETADO_QUEUE, dlqDe(COLA))) {
            amqpAdmin.purgeQueue(cola);
        }
    }

    @AfterEach
    void dejarLosConsumidoresArrancados() {
        simuladorFalla.setActivo(false);
        registry.start();
    }

    private static String dlqDe(String cola) {
        return RabbitNames.dlqDe(cola);
    }

    private long mensajes(String cola) {
        QueueInformation info = amqpAdmin.getQueueInfo(cola);
        return info == null ? 0 : info.getMessageCount();
    }

    private void publicar(String routingKey, String estado, List<Long> reporteIds) {
        rabbitTemplate.convertAndSend(RabbitNames.MANTENIMIENTO_EXCHANGE, routingKey,
                new MantenimientoEvent(900L, 1L, reporteIds, estado, Instant.now()));
    }

    /**
     * Detiene los consumidores: un mensaje que siguiera "unacked" volvería a quedar listo en su cola.
     * Por eso, tras detenerlos, mensajes(cola) == 0 prueba que no se perdió ningún ack/nack.
     */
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
    void unMensajeProcesadoBienSeConfirmaYNoQuedaSinAck(CapturedOutput salida) throws Exception {
        publicar(RabbitNames.RK_MANTENIMIENTO_PROGRAMADO, "PROGRAMADO", List.of());
        esperar(() -> salida.getOut().contains("[ACK] cola=" + COLA), 10_000);

        detenerConsumidores();

        assertThat(mensajes(COLA)).isZero();
        assertThat(mensajes(dlqDe(COLA))).isZero();
        assertThat(ocurrencias(salida.getOut(), "[ACK] cola=" + COLA)).isEqualTo(1);
        assertThat(salida.getOut()).doesNotContain("[NACK]").doesNotContain("[REINTENTO]");
    }

    @Test
    void completadoSeConfirmaEnAmbasColasQueLoRecibenSinDejarNadaSinAck(CapturedOutput salida) throws Exception {
        publicar(RabbitNames.RK_MANTENIMIENTO_COMPLETADO, "COMPLETADO", List.of());
        esperar(() -> salida.getOut().contains("[ACK] cola=" + COLA)
                && salida.getOut().contains("[ACK] cola=" + RabbitNames.NOTIFICACIONES_COMPLETADO_QUEUE), 10_000);

        detenerConsumidores();

        assertThat(mensajes(COLA)).isZero();
        assertThat(mensajes(RabbitNames.NOTIFICACIONES_COMPLETADO_QUEUE)).isZero();
        assertThat(mensajes(dlqDe(COLA))).isZero();
    }

    @Test
    void unErrorNoRecuperableHaceNackUnaSolaVezSinReintentosYVaALaDlq(CapturedOutput salida) throws Exception {
        publicar(RabbitNames.RK_MANTENIMIENTO_PROGRAMADO, "CANCELADO", List.of(1L)); // estado que no existe

        esperar(() -> mensajes(dlqDe(COLA)) == 1, 10_000);
        detenerConsumidores();

        assertThat(mensajes(COLA)).isZero();
        assertThat(mensajes(dlqDe(COLA))).isEqualTo(1);
        assertThat(ocurrencias(salida.getOut(), "[NACK] cola=" + COLA)).isEqualTo(1);
        assertThat(salida.getOut()).doesNotContain("[REINTENTO]").doesNotContain("[ACK] cola=" + COLA);
    }

    /**
     * Una DLQ por cola: un evento inválido que rechazan dos suscriptores (cuadrilla de poda y auditoría) termina en
     * la DLQ de CADA uno, y en ninguna otra; el x-death de cada mensaje apunta a su propia cola de origen.
     */
    @Test
    void cadaColaRechazaHaciaSuPropiaDlqYNoHaciaLasDemas() throws Exception {
        for (String dlq : List.of(RabbitNames.CUADRILLA_PODA_DLQ, RabbitNames.AUDITORIA_REPORTES_DLQ,
                RabbitNames.REPORTES_MANTENIMIENTO_DLQ, RabbitNames.NOTIFICACIONES_COMPLETADO_DLQ)) {
            amqpAdmin.purgeQueue(dlq);
        }
        amqpAdmin.purgeQueue(RabbitNames.CUADRILLA_PODA_QUEUE);
        amqpAdmin.purgeQueue(RabbitNames.AUDITORIA_REPORTES_QUEUE);

        // reporteId nulo: ambos suscriptores lo consideran inválido y lo rechazan sin reintentos.
        rabbitTemplate.convertAndSend(RabbitNames.REPORTES_EVENTS_EXCHANGE, "reporte.creado.poda",
                new com.areasverdes.reportes.event.ReporteEvent(null, 1L, "Plaza", "PODA", "PENDIENTE", "ana@example.com", Instant.now()));

        esperar(() -> mensajes(RabbitNames.CUADRILLA_PODA_DLQ) == 1 && mensajes(RabbitNames.AUDITORIA_REPORTES_DLQ) == 1, 10_000);
        detenerConsumidores();

        assertThat(mensajes(RabbitNames.CUADRILLA_PODA_DLQ)).isEqualTo(1);
        assertThat(mensajes(RabbitNames.AUDITORIA_REPORTES_DLQ)).isEqualTo(1);
        assertThat(mensajes(RabbitNames.REPORTES_MANTENIMIENTO_DLQ)).isZero();
        assertThat(mensajes(RabbitNames.NOTIFICACIONES_COMPLETADO_DLQ)).isZero();
        assertThat(mensajes(RabbitNames.CUADRILLA_PODA_QUEUE)).isZero();
        assertThat(mensajes(RabbitNames.AUDITORIA_REPORTES_QUEUE)).isZero();
        // Se inspeccionan por DLQ: cada mensaje conserva en x-death la cola donde murió.
        assertThat(dlqAdminService.listar(10, RabbitNames.CUADRILLA_PODA_DLQ))
                .singleElement().satisfies(m -> assertThat(m.xDeath().get(0).queue()).isEqualTo(RabbitNames.CUADRILLA_PODA_QUEUE));
        assertThat(dlqAdminService.listar(10, RabbitNames.AUDITORIA_REPORTES_QUEUE)) // acepta la cola de origen
                .singleElement().satisfies(m -> assertThat(m.xDeath().get(0).queue()).isEqualTo(RabbitNames.AUDITORIA_REPORTES_QUEUE));
        assertThat(dlqAdminService.contar()).isEqualTo(2);
        assertThat(dlqAdminService.contarPorDlq(null)).containsEntry(RabbitNames.CUADRILLA_PODA_DLQ, 1L)
                .containsEntry(RabbitNames.REPORTES_MANTENIMIENTO_DLQ, 0L);
    }

    @Test
    void unErrorRecuperableSeIntentaExactamenteTresVecesYVaALaDlqSinDejarNadaSinAck(CapturedOutput salida) throws Exception {
        simuladorFalla.setActivo(true);
        publicar(RabbitNames.RK_MANTENIMIENTO_PROGRAMADO, "PROGRAMADO", List.of(1L));

        esperar(() -> mensajes(dlqDe(COLA)) == 1, 20_000);
        detenerConsumidores();

        assertThat(mensajes(COLA)).as("sin mensajes sin ack en la cola de origen").isZero();
        assertThat(mensajes(dlqDe(COLA))).isEqualTo(1);
        String log = salida.getOut();
        // Un solo retry: 3 intentos en total (no 3 x 3 ni reencolados), el 3.º avisa que es el último.
        assertThat(ocurrencias(log, "[REINTENTO] cola=" + COLA)).isEqualTo(3);
        assertThat(log).contains("intento 1/3 falló").contains("intento 2/3 falló").contains("intento 3/3 falló");
        assertThat(ocurrencias(log, "[DLQ] cola=" + COLA)).isEqualTo(1);
        assertThat(log).doesNotContain("[ACK] cola=" + COLA).doesNotContain("[NACK] cola=" + COLA);
    }
}
