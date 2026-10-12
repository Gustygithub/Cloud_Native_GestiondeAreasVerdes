package com.areasverdes.reportes.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifica a qué suscriptores llega cada routing key, aplicando las reglas de un TOPIC exchange
 * de RabbitMQ (palabras separadas por ".", * = exactamente una palabra, # = cero o más) a los
 * binding keys REALES declarados por cada servicio.
 */
class TopicBindingsTest {

    /** Bindings de ms-areas (com.areasverdes.areas.config.RabbitNames.BK_AREAS_REPORTES_*). */
    private static final String BK_AREAS_CREADOS = "reporte.creado.*";
    private static final String BK_AREAS_RESUELTOS = "reporte.resuelto.*";

    private record Enlace(String cola, String bindingKey) {
    }

    /** Todos los bindings a "reportes.events". Una cola puede tener varios (areas tiene dos). */
    private static final List<Enlace> BINDINGS = List.of(
            new Enlace("areas.reportes.queue", BK_AREAS_CREADOS),
            new Enlace("areas.reportes.queue", BK_AREAS_RESUELTOS),
            new Enlace(RabbitNames.CUADRILLA_PODA_QUEUE, RabbitNames.BK_CUADRILLA_PODA),
            new Enlace(RabbitNames.AUDITORIA_REPORTES_QUEUE, RabbitNames.BK_AUDITORIA));

    /** Como en RabbitMQ: una cola recibe UNA copia aunque coincidan varios de sus bindings. */
    private static Set<String> destinos(String routingKey) {
        return BINDINGS.stream()
                .filter(e -> coincide(e.bindingKey(), routingKey))
                .map(Enlace::cola)
                .collect(Collectors.toSet());
    }

    @Test
    void reporteCreadoBasuraLlegaAAreasYAuditoriaPeroNoALaCuadrillaDePoda() {
        assertThat(destinos("reporte.creado.basura"))
                .containsExactlyInAnyOrder("areas.reportes.queue", "auditoria.reportes.queue")
                .doesNotContain("cuadrilla.poda.queue");
    }

    @Test
    void reporteResueltoPodaLlegaAAuditoriaYAAreasPeroNoALaCuadrilla() {
        assertThat(destinos("reporte.resuelto.poda"))
                .containsExactlyInAnyOrder("auditoria.reportes.queue", "areas.reportes.queue")
                .doesNotContain("cuadrilla.poda.queue");
    }

    @Test
    void reporteCreadoPodaLlegaALosTresSuscriptores() {
        assertThat(destinos("reporte.creado.poda"))
                .containsExactlyInAnyOrder("areas.reportes.queue", "cuadrilla.poda.queue", "auditoria.reportes.queue");
    }

    /** Las reglas del matcher, comprobadas contra la semántica documentada de RabbitMQ. */
    @ParameterizedTest(name = "{0} vs {1} → {2}")
    @CsvSource({
            "reporte.creado.*, reporte.creado.poda,       true",
            "reporte.creado.*, reporte.creado,            false",
            "reporte.creado.*, reporte.creado.poda.extra, false",
            "reporte.#,        reporte,                   true",
            "reporte.#,        reporte.resuelto.poda,     true",
            "reporte.#,        reportes.creado.poda,      false",
            "#.poda,           reporte.creado.poda,       true",
            "reporte.*.poda,   reporte.resuelto.poda,     true"
    })
    void elMatcherSigueLasReglasDeRabbitMQ(String bindingKey, String routingKey, boolean esperado) {
        assertThat(coincide(bindingKey, routingKey)).isEqualTo(esperado);
    }

    // --------------------------------------------- matching de topic (RabbitMQ)

    static boolean coincide(String bindingKey, String routingKey) {
        return coincide(List.of(bindingKey.split("\\.")), 0, List.of(routingKey.split("\\.")), 0);
    }

    private static boolean coincide(List<String> patron, int p, List<String> palabras, int w) {
        if (p == patron.size()) {
            return w == palabras.size();
        }
        String token = patron.get(p);
        if (token.equals("#")) {
            // # consume cero o más palabras.
            for (int i = w; i <= palabras.size(); i++) {
                if (coincide(patron, p + 1, palabras, i)) {
                    return true;
                }
            }
            return false;
        }
        if (w == palabras.size()) {
            return false;
        }
        boolean palabraOk = token.equals("*") || token.equals(palabras.get(w));
        return palabraOk && coincide(patron, p + 1, palabras, w + 1);
    }
}
