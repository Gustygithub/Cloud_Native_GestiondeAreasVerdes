package com.pedidos360.service;

import com.pedidos360.dto.ReporteRequest;
import com.pedidos360.entity.AreaVerde;
import com.pedidos360.entity.CategoriaReporte;
import com.pedidos360.entity.Ciudadano;
import com.pedidos360.entity.Reporte;
import com.pedidos360.repository.AreaVerdeRepository;
import com.pedidos360.repository.CiudadanoRepository;
import com.pedidos360.repository.ReporteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReporteServiceTest {

    @Mock
    private ReporteRepository reporteRepository;
    @Mock
    private AreaVerdeRepository areaVerdeRepository;
    @Mock
    private CiudadanoRepository ciudadanoRepository;

    @InjectMocks
    private ReporteService reporteService;

    private AreaVerde areaVerde;

    @BeforeEach
    void setUp() {
        areaVerde = new AreaVerde("Plaza de Armas", "Centro", com.pedidos360.entity.TipoAreaVerde.PLAZA);
        areaVerde.setId(1L);
    }

    @Test
    void creaCiudadanoNuevoSiNoExisteElEmail() {
        when(areaVerdeRepository.findById(1L)).thenReturn(Optional.of(areaVerde));
        when(ciudadanoRepository.findByEmail("nueva@example.com")).thenReturn(Optional.empty());
        when(ciudadanoRepository.save(any(Ciudadano.class))).thenAnswer(inv -> inv.getArgument(0));
        when(reporteRepository.save(any(Reporte.class))).thenAnswer(inv -> inv.getArgument(0));

        ReporteRequest request = new ReporteRequest();
        request.setAreaVerdeId(1L);
        request.setDescripcion("Basura acumulada en la entrada");
        request.setCategoria(CategoriaReporte.BASURA);

        Reporte reporte = reporteService.crearReporte(request, "nueva@example.com", "Ciudadana Nueva");

        assertThat(reporte.getCiudadano().getEmail()).isEqualTo("nueva@example.com");
        assertThat(reporte.getCreadoPor()).isEqualTo("nueva@example.com");
        verify(ciudadanoRepository).save(any(Ciudadano.class));
    }

    @Test
    void reutilizaCiudadanoExistentePorEmail() {
        Ciudadano existente = new Ciudadano("Ana Torres", "ana@example.com", null);
        existente.setId(5L);

        when(areaVerdeRepository.findById(1L)).thenReturn(Optional.of(areaVerde));
        when(ciudadanoRepository.findByEmail("ana@example.com")).thenReturn(Optional.of(existente));
        when(reporteRepository.save(any(Reporte.class))).thenAnswer(inv -> inv.getArgument(0));

        ReporteRequest request = new ReporteRequest();
        request.setAreaVerdeId(1L);
        request.setDescripcion("Falta poda de árboles");
        request.setCategoria(CategoriaReporte.PODA);

        Reporte reporte = reporteService.crearReporte(request, "ana@example.com", "Ana Torres");

        assertThat(reporte.getCiudadano().getId()).isEqualTo(5L);
        verify(ciudadanoRepository, never()).save(any(Ciudadano.class));
    }
}
