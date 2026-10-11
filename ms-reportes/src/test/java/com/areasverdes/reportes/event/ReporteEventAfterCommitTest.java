package com.areasverdes.reportes.event;

import com.areasverdes.reportes.client.AreaVerdeDto;
import com.areasverdes.reportes.client.AreasRpcClient;
import com.areasverdes.reportes.dto.ReporteRequest;
import com.areasverdes.reportes.entity.CategoriaReporte;
import com.areasverdes.reportes.entity.EstadoReporte;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.outbox.EstadoOutbox;
import com.areasverdes.reportes.outbox.OutboxEvento;
import com.areasverdes.reportes.outbox.OutboxEventoRepository;
import com.areasverdes.reportes.service.ReporteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/**
 * Contexto completo (H2 + transacciones reales) SIN broker: el evento de reporte se guarda en el
 * outbox DENTRO de la transacción del reporte; con rollback no queda ninguno.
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
    @Autowired private OutboxEventoRepository outboxRepository;

    @BeforeEach
    void setUp() {
        outboxRepository.deleteAll();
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
    void crearReporteGuardaElEventoEnElOutboxEnLaMismaTransaccion() {
        Reporte creado = transactionTemplate.execute(status ->
                reporteService.crearReporte(request(CategoriaReporte.PODA), "ana@example.com", "Ana"));

        assertThat(outboxRepository.findAll()).singleElement().satisfies(e -> {
            assertThat(e.getEstado()).isEqualTo(EstadoOutbox.PENDIENTE);
            assertThat(e.getExchange()).isEqualTo("reportes.events");
            assertThat(e.getRoutingKey()).isEqualTo("reporte.creado.poda");
            assertThat(e.getAgregado()).isEqualTo("reporte:" + creado.getId());
            assertThat(e.getPayload()).contains("\"areaVerdeNombre\":\"Plaza de Armas\"");
        });
    }

    @Test
    void siLaTransaccionHaceRollbackNoQuedaEventoEnElOutbox() {
        transactionTemplate.executeWithoutResult(status -> {
            reporteService.crearReporte(request(CategoriaReporte.BASURA), "ana@example.com", "Ana");
            assertThat(outboxRepository.count()).isEqualTo(1); // dentro de la transacción sí está
            status.setRollbackOnly();
        });

        assertThat(outboxRepository.count()).isZero();
    }

    @Test
    void resolverPorElEndpointDeEstadoGuardaReporteResuelto() {
        Reporte creado = reporteService.crearReporte(request(CategoriaReporte.ILUMINACION), "ana@example.com", "Ana");

        reporteService.actualizarEstado(creado.getId(), EstadoReporte.RESUELTO);

        assertThat(outboxRepository.findAll()).extracting(OutboxEvento::getRoutingKey)
                .containsExactly("reporte.creado.iluminacion", "reporte.resuelto.iluminacion");
    }
}
