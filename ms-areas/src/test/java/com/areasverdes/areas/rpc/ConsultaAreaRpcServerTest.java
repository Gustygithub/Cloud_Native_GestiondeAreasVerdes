package com.areasverdes.areas.rpc;

import com.areasverdes.areas.entity.AreaVerde;
import com.areasverdes.areas.entity.EstadoAreaVerde;
import com.areasverdes.areas.entity.TipoAreaVerde;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.when;

@ExtendWith({MockitoExtension.class, OutputCaptureExtension.class})
class ConsultaAreaRpcServerTest {

    @Mock
    private AreaVerdeRepository areaVerdeRepository;

    @InjectMocks
    private ConsultaAreaRpcServer server;

    private static AreaVerde area(long id, EstadoAreaVerde estado) {
        AreaVerde a = new AreaVerde("Plaza de Armas", "Centro", TipoAreaVerde.PLAZA);
        a.setId(id);
        a.setEstado(estado);
        return a;
    }

    @Test
    void areaActivaExisteYEstaDisponible(CapturedOutput salida) {
        when(areaVerdeRepository.findById(1L)).thenReturn(Optional.of(area(1, EstadoAreaVerde.ACTIVA)));

        ConsultaAreaResponse r = server.consultar(new ConsultaAreaRequest(1L), "corr-123");

        assertThat(r.existe()).isTrue();
        assertThat(r.disponibleParaReportes()).isTrue();
        assertThat(r.errorInterno()).isFalse();
        assertThat(r.nombre()).isEqualTo("Plaza de Armas");
        assertThat(r.estado()).isEqualTo("ACTIVA");
        assertThat(salida.getOut())
                .contains("[RPC] areas.consulta.queue respondió área #1 (existe=true, disponible=true) correlationId=corr-123");
    }

    /** Misma regla que GET /api/areas-verdes/{id} (validación HTTP): una INACTIVA se acepta. */
    @Test
    void areaInactivaSeComportaIgualQueConLaValidacionHttp() {
        when(areaVerdeRepository.findById(2L)).thenReturn(Optional.of(area(2, EstadoAreaVerde.INACTIVA)));

        ConsultaAreaResponse r = server.consultar(new ConsultaAreaRequest(2L), "corr-2");

        assertThat(r.existe()).isTrue();
        assertThat(r.estado()).isEqualTo("INACTIVA");
        assertThat(r.disponibleParaReportes()).isTrue();
    }

    @Test
    void areaInexistenteRespondeExisteFalseConMotivoSinLanzar() {
        when(areaVerdeRepository.findById(99L)).thenReturn(Optional.empty());

        ConsultaAreaResponse r = server.consultar(new ConsultaAreaRequest(99L), "corr-99");

        assertThat(r.existe()).isFalse();
        assertThat(r.disponibleParaReportes()).isFalse();
        assertThat(r.errorInterno()).isFalse();
        assertThat(r.motivo()).isEqualTo("Área verde no encontrada: 99");
    }

    @Test
    void unErrorInternoSeRespondeEnVezDeLanzarseAlBroker() {
        when(areaVerdeRepository.findById(5L)).thenThrow(new DataAccessResourceFailureException("base caída"));

        assertThatCode(() -> server.consultar(new ConsultaAreaRequest(5L), "corr-5")).doesNotThrowAnyException();
        ConsultaAreaResponse r = server.consultar(new ConsultaAreaRequest(5L), "corr-5");

        assertThat(r.errorInterno()).isTrue();
        assertThat(r.disponibleParaReportes()).isFalse();
        assertThat(r.motivo()).contains("base caída");
    }

    @Test
    void solicitudSinIdSeRespondeComoError() {
        ConsultaAreaResponse r = server.consultar(new ConsultaAreaRequest(null), null);

        assertThat(r.errorInterno()).isTrue();
        assertThat(r.motivo()).isEqualTo("Solicitud sin areaVerdeId");
    }
}
