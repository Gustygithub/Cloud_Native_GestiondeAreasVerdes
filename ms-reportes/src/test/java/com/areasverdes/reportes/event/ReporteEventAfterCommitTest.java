package com.areasverdes.reportes.event;

import com.areasverdes.reportes.client.AreaVerdeDto;
import com.areasverdes.reportes.client.AreasRpcClient;
import com.areasverdes.reportes.dto.ReporteRequest;
import com.areasverdes.reportes.entity.CategoriaReporte;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.service.ReporteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Contexto completo (H2 + transacciones reales) SIN broker: el evento de reporte sale hacia
 * RabbitMQ solo DESPUÉS del commit, y nunca si la transacción hace rollback.
 */
// Base H2 propia: la de main (jdbc:h2:mem:reportes, DB_CLOSE_DELAY=-1) vive mientras dure la JVM y
// la comparten los otros contextos de test; data.sql fallaría al reinsertar los ciudadanos.
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:reportes_after_commit;DB_CLOSE_DELAY=-1")
class ReporteEventAfterCommitTest {

    @MockBean private RabbitTemplate rabbitTemplate;
    @MockBean private JwtDecoder jwtDecoder;
    /** Modo por defecto ("rabbit"): ReporteService valida con AreasRpcClient. */
    @MockBean private AreasRpcClient areasRpcClient;

    @Autowired private ReporteService reporteService;
    @Autowired private TransactionTemplate transactionTemplate;

    @BeforeEach
    void setUp() {
        when(areasRpcClient.obtenerArea(1L)).thenReturn(new AreaVerdeDto(1L, "Plaza de Armas", "Centro", "PLAZA", "ACTIVA"));
    }

    private static ReporteRequest request(CategoriaReporte categoria) {
        ReporteRequest r = new ReporteRequest();
        r.setAreaVerdeId(1L);
        r.setDescripcion("Prueba Pub/Sub");
        r.setCategoria(categoria);
        return r;
    }

    @Test
    void crearReportePublicaRecienAlConfirmarLaTransaccion() {
        transactionTemplate.executeWithoutResult(status -> {
            reporteService.crearReporte(request(CategoriaReporte.PODA), "ana@example.com", "Ana");
            // Dentro de la transacción todavía no salió nada hacia RabbitMQ.
            verify(rabbitTemplate, never()).convertAndSend(anyString(), anyString(), any(Object.class));
        });

        ArgumentCaptor<Object> evento = ArgumentCaptor.forClass(Object.class);
        verify(rabbitTemplate).convertAndSend(eq("reportes.events"), eq("reporte.creado.poda"), evento.capture());
        assertThat(((ReporteEvent) evento.getValue()).areaVerdeNombre()).isEqualTo("Plaza de Armas");
    }

    @Test
    void siLaTransaccionHaceRollbackNoSePublicaNada() {
        transactionTemplate.executeWithoutResult(status -> {
            reporteService.crearReporte(request(CategoriaReporte.BASURA), "ana@example.com", "Ana");
            status.setRollbackOnly();
        });

        verify(rabbitTemplate, never()).convertAndSend(anyString(), anyString(), any(Object.class));
    }

    @Test
    void resolverPorElEndpointDeEstadoPublicaReporteResueltoTrasElCommit() {
        Reporte creado = reporteService.crearReporte(request(CategoriaReporte.ILUMINACION), "ana@example.com", "Ana");
        clearInvocations(rabbitTemplate);

        reporteService.actualizarEstado(creado.getId(), EstadoReporte.RESUELTO);

        verify(rabbitTemplate).convertAndSend(eq("reportes.events"), eq("reporte.resuelto.iluminacion"), any(ReporteEvent.class));
    }
}
