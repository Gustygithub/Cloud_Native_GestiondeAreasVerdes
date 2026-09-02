package com.areasverdes.areas.service;

import com.areasverdes.areas.client.ReportesClient;
import com.areasverdes.areas.dto.MantenimientoRequest;
import com.areasverdes.areas.entity.*;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import com.areasverdes.areas.repository.MantenimientoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MantenimientoServiceTest {

    @Mock
    private MantenimientoRepository mantenimientoRepository;
    @Mock
    private AreaVerdeRepository areaVerdeRepository;
    @Mock
    private ReportesClient reportesClient;

    @InjectMocks
    private MantenimientoService mantenimientoService;

    private AreaVerde areaVerde;

    @BeforeEach
    void setUp() {
        areaVerde = new AreaVerde("Parque Bicentenario", "Vitacura", TipoAreaVerde.PARQUE);
        areaVerde.setId(1L);
    }

    @Test
    void programaMantenimientoYMarcaElAreaEnMantenimiento() {
        when(areaVerdeRepository.findById(1L)).thenReturn(Optional.of(areaVerde));
        when(mantenimientoRepository.save(any(Mantenimiento.class))).thenAnswer(inv -> inv.getArgument(0));

        MantenimientoRequest request = new MantenimientoRequest();
        request.setAreaVerdeId(1L);
        request.setFechaProgramada(LocalDate.now().plusDays(3));
        request.setReporteIds(List.of(10L));

        Mantenimiento mantenimiento = mantenimientoService.programarMantenimiento(request);

        assertThat(mantenimiento.getReporteIds()).containsExactly(10L);
        assertThat(areaVerde.getEstado()).isEqualTo(EstadoAreaVerde.EN_MANTENIMIENTO);
        // Se llamó a ms-reportes para poner esos reportes EN_MANTENIMIENTO.
        verify(reportesClient).cambiarEstadoLote(eq(List.of(10L)), eq("EN_MANTENIMIENTO"), any());
    }

    @Test
    void rechazaProgramarSiElAreaYaEstaEnMantenimiento() {
        areaVerde.setEstado(EstadoAreaVerde.EN_MANTENIMIENTO);
        when(areaVerdeRepository.findById(1L)).thenReturn(Optional.of(areaVerde));

        MantenimientoRequest request = new MantenimientoRequest();
        request.setAreaVerdeId(1L);
        request.setFechaProgramada(LocalDate.now().plusDays(1));
        request.setReporteIds(List.of(10L));

        assertThatThrownBy(() -> mantenimientoService.programarMantenimiento(request))
                .isInstanceOf(AreaEnMantenimientoException.class);
    }
}
