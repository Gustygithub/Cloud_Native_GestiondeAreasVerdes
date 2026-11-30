package com.areasverdes.reportes.mensajeria;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.areasverdes.reportes.controller.DlqAdminController;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.QueueInformation;
import org.springframework.amqp.rabbit.core.RabbitTemplate;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

/**
 * Las lecturas frecuentes de la DLQ (el panel las hace cada 5 s) se registran en DEBUG; las
 * acciones que cambian la DLQ (reprocesar, purgar) siguen visibles en INFO/WARN.
 */
@ExtendWith(MockitoExtension.class)
class DlqLogNivelesTest {

    private static final String DLQ = "reportes.mantenimiento.queue.dlq";

    @Mock private RabbitTemplate rabbitTemplate;
    @Mock private AmqpAdmin amqpAdmin;

    private DlqAdminService service;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final List<Logger> loggers = List.of(
            (Logger) LoggerFactory.getLogger(DlqAdminService.class),
            (Logger) LoggerFactory.getLogger(DlqAdminController.class));

    @BeforeEach
    void setUp() {
        service = new DlqAdminService(rabbitTemplate, amqpAdmin, new ObjectMapper(), new DlqLock(),
                new DlqProperties(List.of(DLQ)));
        appender.start();
        loggers.forEach(l -> {
            l.addAppender(appender);
            l.setLevel(Level.DEBUG); // capturar también los DEBUG para poder ver su nivel
        });
    }

    @AfterEach
    void tearDown() {
        loggers.forEach(l -> {
            l.detachAppender(appender);
            l.setLevel(null);
        });
    }

    private Level nivelDe(String fragmento) {
        return appender.list.stream()
                .filter(e -> e.getFormattedMessage().contains(fragmento))
                .map(ILoggingEvent::getLevel)
                .findFirst().orElseThrow(() -> new AssertionError("No se registró: " + fragmento));
    }

    @Test
    void consultarYListarSeRegistranEnDebug() {
        when(amqpAdmin.getQueueInfo(DLQ)).thenReturn(new QueueInformation(DLQ, 0, 0));
        when(rabbitTemplate.execute(any())).thenReturn(List.of());

        service.contar();
        service.listar(20);
        new DlqAdminController(service).listar(20, null, null);

        assertThat(nivelDe("[DLQ] Consulta de cantidad")).isEqualTo(Level.DEBUG);
        assertThat(nivelDe("[DLQ] Inspección")).isEqualTo(Level.DEBUG);
        assertThat(nivelDe("solicitó inspeccionar")).isEqualTo(Level.DEBUG);
    }

    @Test
    void reprocesarYPurgarSiguenVisibles() {
        when(rabbitTemplate.execute(any())).thenReturn(new ResultadoReproceso(1, 0));
        when(amqpAdmin.purgeQueue(DLQ)).thenReturn(2);
        DlqAdminController controller = new DlqAdminController(service);

        controller.reprocesar(10, null, null);
        controller.purgar(null, null);

        assertThat(nivelDe("solicitó reprocesar")).isEqualTo(Level.INFO);
        assertThat(nivelDe("[DLQ] Reproceso terminado")).isEqualTo(Level.INFO);
        assertThat(nivelDe("solicitó PURGAR")).isEqualTo(Level.WARN);
        assertThat(nivelDe("[DLQ] Purga")).isEqualTo(Level.WARN);
    }
}
