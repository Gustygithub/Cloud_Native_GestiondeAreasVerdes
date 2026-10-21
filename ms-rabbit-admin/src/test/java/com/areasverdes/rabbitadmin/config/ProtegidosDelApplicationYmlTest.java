package com.areasverdes.rabbitadmin.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.context.annotation.Configuration;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.junit.jupiter.SpringExtension;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Lee el application.yml REAL y comprueba que protege toda la topología de ms-areas y ms-reportes,
 * incluida una dead letter queue por cola de trabajo. Si se agrega una cola o una DLQ permanente al
 * sistema, esta lista (y este test) se actualizan juntas.
 */
@ExtendWith(SpringExtension.class)
@ContextConfiguration(classes = ProtegidosDelApplicationYmlTest.Cfg.class, initializers = ConfigDataApplicationContextInitializer.class)
class ProtegidosDelApplicationYmlTest {

    @Configuration
    @EnableConfigurationProperties(RabbitAdminProperties.class)
    static class Cfg {
    }

    @Autowired
    private RabbitAdminProperties propiedades;

    @Test
    void protegeExchangesColasYUnaDlqPorColaDeTrabajo() {
        assertThat(propiedades.protegidos()).containsExactlyInAnyOrder(
                // exchanges
                "areas.mantenimiento.exchange", "areas.mantenimiento.dlx", "reportes.events", "areas.rpc.exchange",
                // colas de trabajo y RPC
                "reportes.mantenimiento.queue", "notificaciones.completado.queue", "cuadrilla.poda.queue",
                "auditoria.reportes.queue", "areas.reportes.queue", "areas.consulta.queue",
                // una DLQ por cola de trabajo (areas.consulta.queue es RPC y no tiene)
                "reportes.mantenimiento.queue.dlq", "notificaciones.completado.queue.dlq", "cuadrilla.poda.queue.dlq",
                "auditoria.reportes.queue.dlq", "areas.reportes.queue.dlq");
    }

    @Test
    void laDlqUnicaAntiguaYaNoEstaProtegidaPorqueDejoDeExistir() {
        assertThat(propiedades.protegidos()).doesNotContain("areas.mantenimiento.dlq");
    }

    @Test
    void cadaColaDeTrabajoProtegidaTieneSuDlqProtegida() {
        propiedades.protegidos().stream().filter(n -> n.endsWith(".queue") && !n.equals("areas.consulta.queue"))
                .forEach(cola -> assertThat(propiedades.protegidos()).contains(cola + ".dlq"));
    }
}
