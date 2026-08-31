package com.pedidos360.service;

import com.pedidos360.dto.MantenimientoRequest;
import com.pedidos360.entity.*;
import com.pedidos360.repository.AreaVerdeRepository;
import com.pedidos360.repository.MantenimientoRepository;
import com.pedidos360.repository.ReporteRepository;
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
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MantenimientoServiceTest {

    @Mock
    private MantenimientoRepository mantenimientoRepository;
    @Mock
    private AreaVerdeRepository areaVerdeRepository;
    @Mock
    private ReporteRepository reporteRepository;

    @InjectMocks
    private MantenimientoService mantenimientoService;

    private AreaVerde areaVerde;
    private Reporte reporte;

    @BeforeEach
    void setUp() {
        areaVerde = new AreaVerde("Parque Bicentenario", "Vitacura", TipoAreaVerde.PARQUE);
        areaVerde.setId(1L);

        Ciudadano ciudadano = new Ciudadano("Ana Torres", "ana@example.com", null);
        reporte = new Reporte();
        reporte.setId(10L);
        reporte.setCiudadano(ciudadano);
        reporte.setAreaVerde(areaVerde);
        reporte.setDescripcion("Juegos dañados");
        reporte.setCategoria(CategoriaReporte.JUEGOS_DANADOS);
    }

    @Test
    void programaMantenimientoYActualizaEstados() {
        when(areaVerdeRepository.findById(1L)).thenReturn(Optional.of(areaVerde));
        when(reporteRepository.findById(10L)).thenReturn(Optional.of(reporte));
        when(mantenimientoRepository.save(any(Mantenimiento.class))).thenAnswer(inv -> inv.getArgument(0));

        MantenimientoRequest request = new MantenimientoRequest();
        request.setAreaVerdeId(1L);
        request.setFechaProgramada(LocalDate.now().plusDays(3));
        request.setReporteIds(List.of(10L));

        Mantenimiento mantenimiento = mantenimientoService.programarMantenimiento(request);

        assertThat(mantenimiento.getReportes()).containsExactly(reporte);
        assertThat(reporte.getEstado()).isEqualTo(EstadoReporte.EN_MANTENIMIENTO);
        assertThat(areaVerde.getEstado()).isEqualTo(EstadoAreaVerde.EN_MANTENIMIENTO);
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
