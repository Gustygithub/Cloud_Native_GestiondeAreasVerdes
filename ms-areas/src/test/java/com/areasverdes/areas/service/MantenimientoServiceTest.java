package com.areasverdes.areas.service;

import com.areasverdes.areas.dto.MantenimientoRequest;
import com.areasverdes.areas.entity.*;
import com.areasverdes.areas.event.MantenimientoEvent;
import com.areasverdes.areas.event.MantenimientoEventPublisher;
import com.areasverdes.areas.messaging.kafka.MantenimientoKafkaEvent;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import com.areasverdes.areas.repository.MantenimientoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MantenimientoServiceTest {

    @Mock
    private MantenimientoRepository mantenimientoRepository;
    @Mock
    private AreaVerdeRepository areaVerdeRepository;
    @Mock
    private MantenimientoEventPublisher eventPublisher;
    /** Eventos de dominio para Kafka (MantenimientoKafkaProducer los envía tras el commit). */
    @Mock
    private ApplicationEventPublisher eventosDeDominio;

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

        // Se registra el evento "programado" (se publicará en RabbitMQ tras el commit).
        MantenimientoEvent evento = capturarEvento();
        assertThat(evento.areaVerdeId()).isEqualTo(1L);
        assertThat(evento.reporteIds()).containsExactly(10L);
        assertThat(evento.estado()).isEqualTo("PROGRAMADO");
        assertThat(evento.ocurridoEn()).isNotNull();
        assertThat(evento.routingKey()).isEqualTo("mantenimiento.programado");
    }

    @Test
    void completarMantenimientoReactivaElAreaYPublicaEventoCompletado() {
        areaVerde.setEstado(EstadoAreaVerde.EN_MANTENIMIENTO);
        Mantenimiento mantenimiento = new Mantenimiento();
        mantenimiento.setId(5L);
        mantenimiento.setAreaVerde(areaVerde);
        mantenimiento.setReporteIds(List.of(10L, 11L));
        when(mantenimientoRepository.findById(5L)).thenReturn(Optional.of(mantenimiento));
        when(mantenimientoRepository.save(any(Mantenimiento.class))).thenAnswer(inv -> inv.getArgument(0));

        Mantenimiento resultado = mantenimientoService.actualizarEstado(5L, EstadoMantenimiento.COMPLETADO);

        assertThat(resultado.getEstado()).isEqualTo(EstadoMantenimiento.COMPLETADO);
        assertThat(areaVerde.getEstado()).isEqualTo(EstadoAreaVerde.ACTIVA);

        MantenimientoEvent evento = capturarEvento();
        assertThat(evento.mantenimientoId()).isEqualTo(5L);
        assertThat(evento.reporteIds()).containsExactly(10L, 11L);
        assertThat(evento.estado()).isEqualTo("COMPLETADO");
        assertThat(evento.routingKey()).isEqualTo("mantenimiento.completado");
    }

    @Test
    void pasarAEnCursoNoPublicaEventos() {
        Mantenimiento mantenimiento = new Mantenimiento();
        mantenimiento.setId(5L);
        mantenimiento.setAreaVerde(areaVerde);
        when(mantenimientoRepository.findById(5L)).thenReturn(Optional.of(mantenimiento));
        when(mantenimientoRepository.save(any(Mantenimiento.class))).thenAnswer(inv -> inv.getArgument(0));

        mantenimientoService.actualizarEstado(5L, EstadoMantenimiento.EN_CURSO);

        verify(eventPublisher, never()).publicar(any());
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
        verify(eventPublisher, never()).publicar(any());
    }

    // ---------------------------------------------------------------- stream Kafka (auditoría)

    @Test
    void programarEmiteEventoKafkaMantenimientoProgramado() {
        when(areaVerdeRepository.findById(1L)).thenReturn(Optional.of(areaVerde));
        when(mantenimientoRepository.save(any(Mantenimiento.class))).thenAnswer(inv -> {
            Mantenimiento m = inv.getArgument(0);
            m.setId(7L);
            return m;
        });
        MantenimientoRequest request = new MantenimientoRequest();
        request.setAreaVerdeId(1L);
        request.setFechaProgramada(LocalDate.of(2026, 12, 1));
        request.setResponsable("Cuadrilla Norte");
        request.setReporteIds(List.of(10L));

        mantenimientoService.programarMantenimiento(request);

        MantenimientoKafkaEvent evento = capturarEventoKafka();
        assertThat(evento.tipo()).isEqualTo(MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO);
        assertThat(evento.mantenimientoId()).isEqualTo(7L);
        assertThat(evento.areaVerdeId()).isEqualTo(1L);
        assertThat(evento.areaNombre()).isEqualTo("Parque Bicentenario");
        assertThat(evento.fechaProgramada()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(evento.responsable()).isEqualTo("Cuadrilla Norte");
        assertThat(evento.reporteIds()).containsExactly(10L);
        assertThat(evento.origen()).isEqualTo("ms-areas");
        assertThat(evento.schemaVersion()).isEqualTo(1);
        assertThat(evento.eventId()).isNotBlank();
        assertThat(evento.occurredAt()).isNotNull();
    }

    @Test
    void pasarAEnCursoEmiteEventoKafkaIniciadoYCompletarEmiteCompletado() {
        Mantenimiento mantenimiento = new Mantenimiento();
        mantenimiento.setId(5L);
        mantenimiento.setAreaVerde(areaVerde);
        when(mantenimientoRepository.findById(5L)).thenReturn(Optional.of(mantenimiento));
        when(mantenimientoRepository.save(any(Mantenimiento.class))).thenAnswer(inv -> inv.getArgument(0));

        mantenimientoService.actualizarEstado(5L, EstadoMantenimiento.EN_CURSO);
        mantenimientoService.actualizarEstado(5L, EstadoMantenimiento.EN_CURSO); // sin cambio: no emite
        mantenimientoService.actualizarEstado(5L, EstadoMantenimiento.COMPLETADO);

        ArgumentCaptor<MantenimientoKafkaEvent> captor = ArgumentCaptor.forClass(MantenimientoKafkaEvent.class);
        verify(eventosDeDominio, times(2)).publishEvent(captor.capture());
        assertThat(captor.getAllValues()).extracting(MantenimientoKafkaEvent::tipo)
                .containsExactly(MantenimientoKafkaEvent.MANTENIMIENTO_INICIADO, MantenimientoKafkaEvent.MANTENIMIENTO_COMPLETADO);
    }

    @Test
    void volverDeCompletadoAEnCursoNoEmiteMantenimientoIniciado() {
        Mantenimiento mantenimiento = new Mantenimiento();
        mantenimiento.setId(6L);
        mantenimiento.setAreaVerde(areaVerde);
        mantenimiento.setEstado(EstadoMantenimiento.COMPLETADO);
        when(mantenimientoRepository.findById(6L)).thenReturn(Optional.of(mantenimiento));
        when(mantenimientoRepository.save(any(Mantenimiento.class))).thenAnswer(inv -> inv.getArgument(0));

        mantenimientoService.actualizarEstado(6L, EstadoMantenimiento.EN_CURSO);

        // El stream no debe "reabrir" un mantenimiento ya completado.
        verify(eventosDeDominio, never()).publishEvent(any(Object.class));
    }

    /**
     * Solo cubre el rechazo previo al guardado. La garantía de que un rollback posterior a
     * publishEvent no llega a Kafka la prueba KafkaStreamingIntegrationTest
     * (siLaTransaccionHaceRollbackNoSePublicaEnKafka) con un broker embebido.
     */
    @Test
    void siProgramarFallaNoSeEmiteEventoKafka() {
        areaVerde.setEstado(EstadoAreaVerde.EN_MANTENIMIENTO);
        when(areaVerdeRepository.findById(1L)).thenReturn(Optional.of(areaVerde));
        MantenimientoRequest request = new MantenimientoRequest();
        request.setAreaVerdeId(1L);
        request.setFechaProgramada(LocalDate.now().plusDays(1));
        request.setReporteIds(List.of(10L));

        assertThatThrownBy(() -> mantenimientoService.programarMantenimiento(request))
                .isInstanceOf(AreaEnMantenimientoException.class);
        verify(eventosDeDominio, never()).publishEvent(any(Object.class));
    }

    private MantenimientoKafkaEvent capturarEventoKafka() {
        ArgumentCaptor<MantenimientoKafkaEvent> captor = ArgumentCaptor.forClass(MantenimientoKafkaEvent.class);
        verify(eventosDeDominio).publishEvent(captor.capture());
        return captor.getValue();
    }

    private MantenimientoEvent capturarEvento() {
        ArgumentCaptor<MantenimientoEvent> captor = ArgumentCaptor.forClass(MantenimientoEvent.class);
        verify(eventPublisher).publicar(captor.capture());
        return captor.getValue();
    }
}
