package com.areasverdes.reportes.outbox;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OutboxServiceTest {

    @Mock private OutboxEventoRepository repository;
    @Mock private OutboxRelay relay;

    private OutboxService service;

    @BeforeEach
    void setUp() {
        service = new OutboxService(repository, relay, new ObjectMapper(),
                new OutboxProperties(true, true, 2000, 5000, 10, 60000, 7, 3600000, 60000));
    }

    @Test
    void elResumenIncluyeLosUltimosCincoEnviadosAunqueHayaPendientes() {
        OutboxEvento enviado = new OutboxEvento("ex", "rk.enviado", "{}", "com.Ejemplo", "agg:1");
        enviado.setId(8L);
        enviado.marcarEnviado();
        OutboxEvento pendiente = new OutboxEvento("ex", "rk.pendiente", "{}", "com.Ejemplo", "agg:2");
        pendiente.setId(9L);
        when(repository.findTop5ByEstadoOrderByEnviadoEnDesc(EstadoOutbox.ENVIADO)).thenReturn(java.util.List.of(enviado));
        when(repository.findTop20ByOrderByIdDesc()).thenReturn(java.util.List.of(pendiente));

        OutboxResumen resumen = service.resumen();

        assertThat(resumen.ultimosEnviados()).singleElement().satisfies(e -> {
            assertThat(e.id()).isEqualTo(8L);
            assertThat(e.estado()).isEqualTo("ENVIADO");
            assertThat(e.enviadoEn()).isNotNull();
        });
        assertThat(resumen.ultimos()).extracting(OutboxEventoDto::id).containsExactly(9L);
    }
}
