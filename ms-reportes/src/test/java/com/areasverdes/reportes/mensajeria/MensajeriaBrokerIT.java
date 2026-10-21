package com.areasverdes.reportes.mensajeria;

import com.areasverdes.reportes.config.RabbitNames;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.event.MantenimientoEvent;
import com.areasverdes.reportes.repository.ReporteRepository;
import com.rabbitmq.client.GetResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.Instant;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prueba contra un RabbitMQ REAL (docker compose up -d). NO corre con "mvn test":
 *
 *   mvn test -Dtest=MensajeriaBrokerIT -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 *
 * Arranca los listeners y usa las colas reales: no correrlo con ms-reportes levantado a la vez
 * (competirían por los mensajes). Vacía las colas de mantenimiento al empezar.
 */
@EnabledIfSystemProperty(named = "rabbit.it", matches = "true")
@SpringBootTest(properties = "spring.rabbitmq.listener.simple.auto-startup=true")
class MensajeriaBrokerIT {

    @MockBean
    private JwtDecoder jwtDecoder;

    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private AmqpAdmin amqpAdmin;
    @Autowired private DlqAdminService dlqAdminService;
    @Autowired private MensajeriaMonitor monitor;
    @Autowired private SimuladorFalla simuladorFalla;
    @Autowired private ReporteRepository reporteRepository;

    @BeforeEach
    void limpiar() {
        simuladorFalla.setActivo(false);
        amqpAdmin.purgeQueue(RabbitNames.REPORTES_MANTENIMIENTO_QUEUE);
        amqpAdmin.purgeQueue(RabbitNames.NOTIFICACIONES_COMPLETADO_QUEUE);
        dlqAdminService.purgar(); // todas las DLQ (las que aún no existan se tratan como vacías)
    }

    private long mensajesEnDlq() {
        var info = amqpAdmin.getQueueInfo(RabbitNames.REPORTES_MANTENIMIENTO_DLQ);
        return info == null ? 0 : info.getMessageCount();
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
    void fallaTransitoria_vaALaDlqConXDeath_yAlReprocesarSeAplica() throws Exception {
        long reporteId = 1L;
        MantenimientoEvent evento = new MantenimientoEvent(500L, 1L, List.of(reporteId), "PROGRAMADO", Instant.now());

        // 1) Con la falla activa: 3 intentos (1 s + 2 s de backoff) y luego rechazo → DLQ.
        simuladorFalla.setActivo(true);
        rabbitTemplate.convertAndSend(RabbitNames.MANTENIMIENTO_EXCHANGE, RabbitNames.RK_MANTENIMIENTO_PROGRAMADO, evento);
        esperar(() -> mensajesEnDlq() == 1, 15_000);

        // 2) Inspección sin consumir: x-death real de RabbitMQ con el exchange/routing key originales.
        List<MensajeDlq> mensajes = dlqAdminService.listar(20);
        assertThat(mensajes).hasSize(1);
        MensajeDlq m = mensajes.get(0);
        System.out.println("[IT] Mensaje en DLQ: " + m);
        assertThat(m.exchangeOriginal()).isEqualTo(RabbitNames.MANTENIMIENTO_EXCHANGE);
        assertThat(m.routingKeyOriginal()).isEqualTo(RabbitNames.RK_MANTENIMIENTO_PROGRAMADO);
        assertThat(m.xDeath().get(0).queue()).isEqualTo(RabbitNames.REPORTES_MANTENIMIENTO_QUEUE);
        assertThat(m.xDeath().get(0).reason()).isEqualTo("rejected");
        assertThat(m.contentType()).isEqualTo("application/json");
        assertThat(dlqAdminService.contar()).isEqualTo(1); // sigue ahí: listar no consume

        // 3) El monitor ve la DLQ con mensajes.
        assertThat(monitor.revisar().alertas()).contains("[ALERTA] DLQ " + RabbitNames.REPORTES_MANTENIMIENTO_DLQ + " con 1 mensajes sin procesar");

        // 4) Se desactiva la falla y se reprocesa (vuelve solo a reportes.mantenimiento.queue): el listener
        //    lo aplica y la DLQ queda vacía.
        simuladorFalla.setActivo(false);
        assertThat(dlqAdminService.reprocesar(10).reprocesados()).isEqualTo(1);
        esperar(() -> reporteRepository.findById(reporteId).map(r -> r.getEstado() == EstadoReporte.EN_MANTENIMIENTO).orElse(false), 10_000);
        assertThat(dlqAdminService.contar()).isZero();
        assertThat(monitor.revisar().alertas()).noneMatch(a -> a.contains("DLQ"));
    }

    @Test
    void purgarVaciaLaDlqReal() throws Exception {
        // Rechazo manual (sin listener de por medio) para dejar un mensaje en la DLQ.
        simuladorFalla.setActivo(true);
        MantenimientoEvent evento = new MantenimientoEvent(501L, 1L, List.of(2L), "PROGRAMADO", Instant.now());
        rabbitTemplate.convertAndSend(RabbitNames.MANTENIMIENTO_EXCHANGE, RabbitNames.RK_MANTENIMIENTO_PROGRAMADO, evento);
        esperar(() -> mensajesEnDlq() == 1, 15_000);

        assertThat(dlqAdminService.purgar()).isEqualTo(1);
        assertThat(dlqAdminService.contar()).isZero();
        GetResponse nada = rabbitTemplate.execute(ch -> ch.basicGet(RabbitNames.REPORTES_MANTENIMIENTO_DLQ, false));
        assertThat(nada).isNull();
    }
}
