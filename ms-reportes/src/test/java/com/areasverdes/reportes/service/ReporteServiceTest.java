package com.areasverdes.reportes.service;

import com.areasverdes.reportes.client.AreaVerdeDto;
import com.areasverdes.reportes.client.AreasClient;
import com.areasverdes.reportes.dto.ReporteRequest;
import com.areasverdes.reportes.entity.CategoriaReporte;
import com.areasverdes.reportes.entity.Ciudadano;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.repository.CiudadanoRepository;
import com.areasverdes.reportes.repository.ReporteRepository;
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
    private CiudadanoRepository ciudadanoRepository;
    @Mock
    private AreasClient areasClient;

    @InjectMocks
    private ReporteService reporteService;

    private AreaVerdeDto area;

    @BeforeEach
    void setUp() {
        area = new AreaVerdeDto(1L, "Plaza de Armas", "Centro", "PLAZA", "ACTIVA");
    }

    @Test
    void creaCiudadanoNuevoSiNoExisteElEmail() {
        when(areasClient.obtenerArea(1L)).thenReturn(area);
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
        assertThat(reporte.getAreaVerdeNombre()).isEqualTo("Plaza de Armas");
        verify(ciudadanoRepository).save(any(Ciudadano.class));
    }

    @Test
    void reutilizaCiudadanoExistentePorEmail() {
        Ciudadano existente = new Ciudadano("Ana Torres", "ana@example.com", null);
        existente.setId(5L);

        when(areasClient.obtenerArea(1L)).thenReturn(area);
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
