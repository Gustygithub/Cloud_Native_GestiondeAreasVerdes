package com.areasverdes.reportes.service;

import com.areasverdes.reportes.client.AreaVerdeDto;
import com.areasverdes.reportes.client.ValidadorArea;
import com.areasverdes.reportes.dto.ReporteRequest;
import com.areasverdes.reportes.entity.CategoriaReporte;
import com.areasverdes.reportes.entity.Ciudadano;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.event.ReporteEvent;
import com.areasverdes.reportes.event.ReporteEventPublisher;
import com.areasverdes.reportes.messaging.kafka.ReporteKafkaEvent;
import com.areasverdes.reportes.repository.CiudadanoRepository;
import com.areasverdes.reportes.repository.ReporteRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReporteServiceTest {

    @Mock
    private ReporteRepository reporteRepository;
    @Mock
    private CiudadanoRepository ciudadanoRepository;
    @Mock
    private ValidadorArea validadorArea;
    @Mock
    private ReporteEventPublisher eventPublisher;
    /** Eventos de Kafka (ReporteKafkaEvent) que salen después del commit. */
    @Mock
    private ApplicationEventPublisher applicationEvents;

    @InjectMocks
    private ReporteService reporteService;

    private AreaVerdeDto area;

    @BeforeEach
    void setUp() {
        area = new AreaVerdeDto(1L, "Plaza de Armas", "Centro", "PLAZA", "ACTIVA");
    }

    @Test
    void creaCiudadanoNuevoSiNoExisteElEmail() {
        when(validadorArea.obtenerArea(1L)).thenReturn(area);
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

        when(validadorArea.obtenerArea(1L)).thenReturn(area);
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

    // ---------------------------------------------------------- Publish/Subscribe

    private ReporteEvent eventoPublicado() {
        ArgumentCaptor<ReporteEvent> captor = ArgumentCaptor.forClass(ReporteEvent.class);
        verify(eventPublisher).publicar(captor.capture());
        return captor.getValue();
    }

    private static Reporte reporte(long id, CategoriaReporte categoria, EstadoReporte estado) {
        Reporte r = new Reporte();
        r.setId(id);
        r.setAreaVerdeId(1L);
        r.setAreaVerdeNombre("Plaza de Armas");
        r.setCategoria(categoria);
        r.setEstado(estado);
        r.setCiudadano(new Ciudadano("Ana", "ana@example.com", null));
        return r;
    }

    @Test
    void crearReportePublicaReporteCreadoConLaCategoriaEnMinuscula() {
        when(validadorArea.obtenerArea(1L)).thenReturn(area);
        when(ciudadanoRepository.findByEmail("ana@example.com"))
                .thenReturn(Optional.of(new Ciudadano("Ana", "ana@example.com", null)));
        when(reporteRepository.save(any(Reporte.class))).thenAnswer(inv -> inv.getArgument(0));

        ReporteRequest request = new ReporteRequest();
        request.setAreaVerdeId(1L);
        request.setDescripcion("Rama a punto de caer");
        request.setCategoria(CategoriaReporte.PODA);
        reporteService.crearReporte(request, "ana@example.com", "Ana");

        ReporteEvent evento = eventoPublicado();
        assertThat(evento.routingKey()).isEqualTo("reporte.creado.poda");
        assertThat(evento.categoria()).isEqualTo("PODA");
        assertThat(evento.estado()).isEqualTo("PENDIENTE");
        assertThat(evento.areaVerdeNombre()).isEqualTo("Plaza de Armas");
        assertThat(evento.ciudadanoEmail()).isEqualTo("ana@example.com");
        assertThat(evento.ocurridoEn()).isNotNull();
    }

    @Test
    void pasarAResueltoPorElEndpointPublicaReporteResuelto() {
        when(reporteRepository.findById(7L)).thenReturn(Optional.of(reporte(7, CategoriaReporte.BASURA, EstadoReporte.EN_REVISION)));
        when(reporteRepository.save(any(Reporte.class))).thenAnswer(inv -> inv.getArgument(0));

        reporteService.actualizarEstado(7L, EstadoReporte.RESUELTO);

        ReporteEvent evento = eventoPublicado();
        assertThat(evento.reporteId()).isEqualTo(7L);
        assertThat(evento.routingKey()).isEqualTo("reporte.resuelto.basura");
    }

    @Test
    void cambiosDeEstadoQueNoSonResueltoNoPublican() {
        when(reporteRepository.findById(7L)).thenReturn(Optional.of(reporte(7, CategoriaReporte.PODA, EstadoReporte.PENDIENTE)));
        when(reporteRepository.save(any(Reporte.class))).thenAnswer(inv -> inv.getArgument(0));

        reporteService.actualizarEstado(7L, EstadoReporte.EN_REVISION);

        verify(eventPublisher, never()).publicar(any());
    }

    @Test
    void elLoteDeMantenimientoPublicaSoloLosQueRecienPasanAResuelto() {
        Reporte enMantenimiento = reporte(1, CategoriaReporte.PODA, EstadoReporte.EN_MANTENIMIENTO);
        Reporte yaResuelto = reporte(2, CategoriaReporte.BASURA, EstadoReporte.RESUELTO);
        when(reporteRepository.findByIdIn(List.of(1L, 2L))).thenReturn(List.of(enMantenimiento, yaResuelto));
        when(reporteRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        reporteService.cambiarEstadoLote(List.of(1L, 2L), EstadoReporte.RESUELTO, null);

        // Solo el #1 cambió de estado: el #2 ya estaba resuelto (p. ej. reentrega del mensaje).
        ReporteEvent evento = eventoPublicado();
        assertThat(evento.reporteId()).isEqualTo(1L);
        assertThat(evento.routingKey()).isEqualTo("reporte.resuelto.poda");
    }

    @Test
    void elLoteAEnMantenimientoNoPublicaEventosDeReportes() {
        when(reporteRepository.findByIdIn(List.of(1L))).thenReturn(List.of(reporte(1, CategoriaReporte.PODA, EstadoReporte.PENDIENTE)));
        when(reporteRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        reporteService.cambiarEstadoLote(List.of(1L), EstadoReporte.EN_MANTENIMIENTO, 9L);

        verify(eventPublisher, never()).publicar(any());
    }

    // ---------------------------------------------------------- Stream Kafka (ApplicationEvent)

    private List<ReporteKafkaEvent> eventosKafka(int cantidad) {
        ArgumentCaptor<ReporteKafkaEvent> captor = ArgumentCaptor.forClass(ReporteKafkaEvent.class);
        verify(applicationEvents, times(cantidad)).publishEvent(captor.capture());
        return captor.getAllValues();
    }

    @Test
    void crearReporteEmiteReporteCreadoParaKafka() {
        when(validadorArea.obtenerArea(1L)).thenReturn(area);
        when(ciudadanoRepository.findByEmail("ana@example.com"))
                .thenReturn(Optional.of(new Ciudadano("Ana", "ana@example.com", null)));
        when(reporteRepository.save(any(Reporte.class))).thenAnswer(inv -> {
            Reporte r = inv.getArgument(0);
            r.setId(15L);
            return r;
        });

        ReporteRequest request = new ReporteRequest();
        request.setAreaVerdeId(1L);
        request.setDescripcion("Luminaria apagada");
        request.setCategoria(CategoriaReporte.ILUMINACION);
        reporteService.crearReporte(request, "ana@example.com", "Ana");

        assertThat(eventosKafka(1)).singleElement().satisfies(e -> {
            assertThat(e.tipo()).isEqualTo(ReporteKafkaEvent.TIPO_CREADO);
            assertThat(e.reporteId()).isEqualTo(15L);
            assertThat(e.areaVerdeId()).isEqualTo(1L);
            assertThat(e.categoria()).isEqualTo("ILUMINACION");
            assertThat(e.estadoAnterior()).isNull();
            assertThat(e.estadoNuevo()).isEqualTo("PENDIENTE");
        });
    }

    @Test
    void elLoteEmiteEstadoCambiadoSoloParaLosReportesQueCambiaron() {
        Reporte pendiente = reporte(1, CategoriaReporte.PODA, EstadoReporte.PENDIENTE);
        Reporte yaEnMantenimiento = reporte(2, CategoriaReporte.BASURA, EstadoReporte.EN_MANTENIMIENTO);
        when(reporteRepository.findByIdIn(List.of(1L, 2L))).thenReturn(List.of(pendiente, yaEnMantenimiento));
        when(reporteRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        reporteService.cambiarEstadoLote(List.of(1L, 2L), EstadoReporte.EN_MANTENIMIENTO, 9L);

        assertThat(eventosKafka(1)).singleElement().satisfies(e -> {
            assertThat(e.tipo()).isEqualTo(ReporteKafkaEvent.TIPO_ESTADO_CAMBIADO);
            assertThat(e.reporteId()).isEqualTo(1L);
            assertThat(e.estadoAnterior()).isEqualTo("PENDIENTE");
            assertThat(e.estadoNuevo()).isEqualTo("EN_MANTENIMIENTO");
        });
    }

    @Test
    void laReentregaIdempotenteDelLoteNoEmiteEventosKafka() {
        Reporte r1 = reporte(1, CategoriaReporte.PODA, EstadoReporte.EN_MANTENIMIENTO);
        Reporte r2 = reporte(2, CategoriaReporte.BASURA, EstadoReporte.EN_MANTENIMIENTO);
        when(reporteRepository.findByIdIn(List.of(1L, 2L))).thenReturn(List.of(r1, r2));
        when(reporteRepository.saveAll(any())).thenAnswer(inv -> inv.getArgument(0));

        reporteService.cambiarEstadoLote(List.of(1L, 2L), EstadoReporte.EN_MANTENIMIENTO, 9L);

        verify(applicationEvents, never()).publishEvent(any());
    }

    @Test
    void actualizarAlMismoEstadoNoEmiteEventoKafka() {
        when(reporteRepository.findById(7L)).thenReturn(Optional.of(reporte(7, CategoriaReporte.PODA, EstadoReporte.EN_REVISION)));
        when(reporteRepository.save(any(Reporte.class))).thenAnswer(inv -> inv.getArgument(0));

        reporteService.actualizarEstado(7L, EstadoReporte.EN_REVISION);

        verify(applicationEvents, never()).publishEvent(any());
    }

    @Test
    void actualizarAOtroEstadoEmiteEstadoCambiadoConElEstadoAnterior() {
        when(reporteRepository.findById(7L)).thenReturn(Optional.of(reporte(7, CategoriaReporte.PODA, EstadoReporte.PENDIENTE)));
        when(reporteRepository.save(any(Reporte.class))).thenAnswer(inv -> inv.getArgument(0));

        reporteService.actualizarEstado(7L, EstadoReporte.EN_REVISION);

        assertThat(eventosKafka(1)).singleElement().satisfies(e -> {
            assertThat(e.estadoAnterior()).isEqualTo("PENDIENTE");
            assertThat(e.estadoNuevo()).isEqualTo("EN_REVISION");
        });
    }
}
