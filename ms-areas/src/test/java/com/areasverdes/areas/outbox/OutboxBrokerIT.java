package com.areasverdes.areas.outbox;

import com.areasverdes.areas.config.RabbitNames;
import com.areasverdes.areas.dto.MantenimientoRequest;
import com.areasverdes.areas.entity.Mantenimiento;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import com.areasverdes.areas.entity.EstadoAreaVerde;
import com.areasverdes.areas.service.MantenimientoService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Binding;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.security.oauth2.jwt.JwtDecoder;

import java.time.LocalDate;
import java.util.List;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ack del productor + outbox contra un RabbitMQ REAL. No corre con "mvn test":
 *
 *   mvn test -Dtest='OutboxBrokerIT#conBroker*' -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 *   mvn test -Dtest='OutboxBrokerIT#returnSinBinding*' -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 *   # con el broker DETENIDO (docker compose stop rabbitmq); arrancarlo durante la espera:
 *   mvn test -Dtest='OutboxBrokerIT#brokerCaido*' -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
 *
 * Los mantenimientos se programan con la lista de reportes VACÍA: si un ms-reportes los consume,
 * no cambia ningún reporte. Los listeners de este contexto no arrancan.
 */
@EnabledIfSystemProperty(named = "rabbit.it", matches = "true")
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:areas_outbox_it;DB_CLOSE_DELAY=-1",
        "outbox.programado-habilitado=true",
        "outbox.envio-inmediato=true"})
@ExtendWith(OutputCaptureExtension.class)
class OutboxBrokerIT {

    @MockBean private JwtDecoder jwtDecoder;

    @Autowired private MantenimientoService mantenimientoService;
    @Autowired private OutboxEventoRepository outboxRepository;
    @Autowired private AreaVerdeRepository areaVerdeRepository;
    @Autowired private AmqpAdmin amqpAdmin;

    @BeforeEach
    void areasLibres() {
        areaVerdeRepository.findAll().forEach(a -> {
            a.setEstado(EstadoAreaVerde.ACTIVA);
            areaVerdeRepository.save(a);
        });
    }

    private Mantenimiento programar(long areaId) {
        MantenimientoRequest r = new MantenimientoRequest();
        r.setAreaVerdeId(areaId);
        r.setFechaProgramada(LocalDate.now().plusDays(1));
        r.setReporteIds(List.of());
        return mantenimientoService.programarMantenimiento(r);
    }

    private OutboxEvento eventoDe(Mantenimiento m) {
        return outboxRepository.findAll().stream()
                .filter(e -> e.getAgregado().equals("mantenimiento:" + m.getId())).findFirst().orElseThrow();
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
    void conBrokerSeEnviaEnMilisegundosConConfirm(CapturedOutput salida) throws Exception {
        long inicio = System.currentTimeMillis();
        Mantenimiento m = programar(1L);

        esperar(() -> eventoDe(m).getEstado() == EstadoOutbox.ENVIADO, 10_000);
        System.out.println("[IT] ENVIADO en " + (System.currentTimeMillis() - inicio) + " ms");
        assertThat(salida.getOut()).contains("[CONFIRM] Broker confirmó mantenimiento.programado (id outbox-areas-");
    }

    @Test
    void returnSinBindingQuedaPendienteYSeEnviaAlRestaurarElBinding(CapturedOutput salida) throws Exception {
        Binding binding = new Binding("reportes.mantenimiento.queue",
                Binding.DestinationType.QUEUE, RabbitNames.MANTENIMIENTO_EXCHANGE, RabbitNames.RK_MANTENIMIENTO_PROGRAMADO, null);
        amqpAdmin.removeBinding(binding);
        try {
            Mantenimiento m = programar(2L);

            esperar(() -> eventoDe(m).getIntentos() >= 1, 10_000);
            OutboxEvento e = eventoDe(m);
            System.out.println("[IT] Tras el return: estado=" + e.getEstado() + " intentos=" + e.getIntentos() + " error=" + e.getUltimoError());
            assertThat(e.getEstado()).isEqualTo(EstadoOutbox.PENDIENTE);
            assertThat(e.getUltimoError()).contains("NO_ROUTE");
            assertThat(salida.getOut()).contains("[RETURN] Mensaje no enrutable areas.mantenimiento.exchange/mantenimiento.programado: NO_ROUTE");

            amqpAdmin.declareBinding(binding); // lo que hace ms-reportes al reiniciar
            esperar(() -> eventoDe(m).getEstado() == EstadoOutbox.ENVIADO, 30_000);
            System.out.println("[IT] Con el binding restaurado: ENVIADO tras " + eventoDe(m).getIntentos() + " intento(s) fallido(s)");
        } finally {
            amqpAdmin.declareBinding(binding); // idempotente: nunca dejar el binding borrado
        }
    }

    @Test
    void brokerCaidoGuardaSinErrorYEnviaAlVolverElBroker(CapturedOutput salida) throws Exception {
        Mantenimiento m = programar(3L); // no lanza aunque el broker esté caído

        OutboxEvento e = eventoDe(m);
        System.out.println("[IT] Broker caído: programado sin error, outbox estado=" + e.getEstado());
        assertThat(e.getEstado()).isEqualTo(EstadoOutbox.PENDIENTE);
        System.out.println("[IT] >>> ARRANCAR EL BROKER AHORA (docker compose start rabbitmq) <<<");

        esperar(() -> eventoDe(m).getEstado() == EstadoOutbox.ENVIADO, 120_000);
        System.out.println("[IT] ENVIADO al volver el broker; intentos=" + eventoDe(m).getIntentos());
        assertThat(eventoDe(m).getIntentos()).isZero(); // un broker caído no consume intentos
    }
}
