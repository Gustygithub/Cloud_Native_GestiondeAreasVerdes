package com.areasverdes.kafkaadmin.service;

import com.areasverdes.kafkaadmin.exception.SolicitudInvalidaException;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Whitelist y validación de valores de las configs de tópico (antes de llegar al broker). */
class ReglasConfigTopicoTest {

    @Test
    void normalizaLasPoliticasDeLimpiezaValidas() {
        assertThat(ReglasConfigTopico.validar(Map.of("cleanup.policy", "delete"), false)).containsEntry("cleanup.policy", "delete");
        assertThat(ReglasConfigTopico.validar(Map.of("cleanup.policy", "COMPACT"), false)).containsEntry("cleanup.policy", "compact");
        assertThat(ReglasConfigTopico.validar(Map.of("cleanup.policy", "delete, compact"), false))
                .containsEntry("cleanup.policy", "compact,delete");
    }

    @Test
    void rechazaPoliticasDeLimpiezaDesconocidas() {
        assertThatThrownBy(() -> ReglasConfigTopico.validar(Map.of("cleanup.policy", "borrar"), false))
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("cleanup.policy");
    }

    @Test
    void retentionMsAdmiteMenosUnoComoInfinitoPeroNoMenos() {
        assertThat(ReglasConfigTopico.validar(Map.of("retention.ms", "-1"), false)).containsEntry("retention.ms", "-1");
        assertThat(ReglasConfigTopico.validar(Map.of("retention.ms", " 604800000 "), false)).containsEntry("retention.ms", "604800000");
        assertThatThrownBy(() -> ReglasConfigTopico.validar(Map.of("retention.ms", "-2"), false))
                .isInstanceOf(SolicitudInvalidaException.class);
        assertThatThrownBy(() -> ReglasConfigTopico.validar(Map.of("retention.ms", "siete días"), false))
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("número entero");
    }

    @Test
    void validaProporcionYMinIsr() {
        assertThat(ReglasConfigTopico.validar(Map.of("min.cleanable.dirty.ratio", "0.1"), false))
                .containsEntry("min.cleanable.dirty.ratio", "0.1");
        assertThatThrownBy(() -> ReglasConfigTopico.validar(Map.of("min.cleanable.dirty.ratio", "1.5"), false))
                .isInstanceOf(SolicitudInvalidaException.class);
        assertThatThrownBy(() -> ReglasConfigTopico.validar(Map.of("min.insync.replicas", "0"), false))
                .isInstanceOf(SolicitudInvalidaException.class);
    }

    @Test
    void rechazaClavesFueraDeLaWhitelist() {
        assertThatThrownBy(() -> ReglasConfigTopico.validar(Map.of("unclean.leader.election.enable", "true"), false))
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("Configuración no permitida: unclean.leader.election.enable");
    }

    @Test
    void nuloSoloSeAdmiteEnElPatchParaRestablecer() {
        Map<String, String> conNulo = new HashMap<>();
        conNulo.put("segment.ms", null);
        assertThat(ReglasConfigTopico.validar(conNulo, true)).containsEntry("segment.ms", null);
        assertThatThrownBy(() -> ReglasConfigTopico.validar(conNulo, false))
                .isInstanceOf(SolicitudInvalidaException.class)
                .hasMessageContaining("obligatorio");
        assertThatThrownBy(() -> ReglasConfigTopico.validar(Map.of("segment.ms", " "), true))
                .isInstanceOf(SolicitudInvalidaException.class);
    }
}
