package com.areasverdes.areas.event;

import com.areasverdes.areas.dto.MantenimientoRequest;
import com.areasverdes.areas.entity.EstadoMantenimiento;
import com.areasverdes.areas.entity.Mantenimiento;
import com.areasverdes.areas.repository.MantenimientoRepository;
import com.areasverdes.areas.service.AreaEnMantenimientoException;
import com.areasverdes.areas.service.MantenimientoService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.annotation.DirtiesContext;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/**
 * Contexto Spring completo (H2 + transacciones reales) SIN broker: RabbitTemplate y
 * JwtDecoder son mocks. Comprueba que el evento sale hacia RabbitMQ solo tras el commit.
 */
@SpringBootTest
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_EACH_TEST_METHOD)
class MantenimientoEventIntegrationTest {

    @MockBean
    private RabbitTemplate rabbitTemplate;
    @MockBean
    private JwtDecoder jwtDecoder;

    @Autowired
    private MantenimientoService mantenimientoService;
    @Autowired
    private MantenimientoRepository mantenimientoRepository;

    private static MantenimientoRequest request(long areaId, List<Long> reporteIds) {
        MantenimientoRequest request = new MantenimientoRequest();
        request.setAreaVerdeId(areaId);
        request.setFechaProgramada(LocalDate.now().plusDays(2));
        request.setReporteIds(reporteIds);
        return request;
    }

    @Test
    void programarYCompletarPublicanTrasElCommitConSusRoutingKeys() {
        Mantenimiento m = mantenimientoService.programarMantenimiento(request(1L, List.of(1L, 2L)));
        verify(rabbitTemplate).convertAndSend(
                eq("areas.mantenimiento.exchange"), eq("mantenimiento.programado"), any(MantenimientoEvent.class));

        mantenimientoService.actualizarEstado(m.getId(), EstadoMantenimiento.COMPLETADO);
        verify(rabbitTemplate).convertAndSend(
                eq("areas.mantenimiento.exchange"), eq("mantenimiento.completado"), any(MantenimientoEvent.class));
    }

    @Test
    void siLaTransaccionFallaNoSePublicaNada() {
        mantenimientoService.programarMantenimiento(request(2L, List.of(3L)));
        long antes = mantenimientoRepository.count();

        // El área 2 ya está EN_MANTENIMIENTO → excepción → rollback → sin evento nuevo.
        assertThatThrownBy(() -> mantenimientoService.programarMantenimiento(request(2L, List.of(4L))))
                .isInstanceOf(AreaEnMantenimientoException.class);

        verify(rabbitTemplate).convertAndSend(eq("areas.mantenimiento.exchange"), eq("mantenimiento.programado"),
                any(MantenimientoEvent.class)); // solo la primera
        verify(rabbitTemplate, never()).convertAndSend(eq("areas.mantenimiento.exchange"), eq("mantenimiento.completado"),
                any(MantenimientoEvent.class));
        assertThat(mantenimientoRepository.count()).isEqualTo(antes);
    }
}
