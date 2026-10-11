package com.areasverdes.reportes.config;

import com.areasverdes.reportes.client.AreaVerdeDto;
import com.areasverdes.reportes.client.AreasClient;
import com.areasverdes.reportes.client.AreasRpcClient;
import com.areasverdes.reportes.dto.ReporteRequest;
import com.areasverdes.reportes.entity.CategoriaReporte;
import com.areasverdes.reportes.entity.Ciudadano;
import com.areasverdes.reportes.entity.Reporte;
import com.areasverdes.reportes.event.ReporteEventPublisher;
import com.areasverdes.reportes.repository.CiudadanoRepository;
import com.areasverdes.reportes.repository.ReporteRepository;
import com.areasverdes.reportes.service.ReporteService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** ReporteService valida el área con RPC o con HTTP según app.areas.consulta-modo. */
class ValidadorAreaConfigTest {

    private final AreasRpcClient rpc = mock(AreasRpcClient.class);
    private final AreasClient http = mock(AreasClient.class);

    private ApplicationContextRunner contexto() {
        ReporteRepository reporteRepository = mock(ReporteRepository.class);
        CiudadanoRepository ciudadanoRepository = mock(CiudadanoRepository.class);
        when(ciudadanoRepository.findByEmail("ana@example.com"))
                .thenReturn(Optional.of(new Ciudadano("Ana", "ana@example.com", null)));
        when(reporteRepository.save(any(Reporte.class))).thenAnswer(inv -> inv.getArgument(0));
        AreaVerdeDto area = new AreaVerdeDto(1L, "Plaza de Armas", null, null, "ACTIVA");
        when(rpc.obtenerArea(1L)).thenReturn(area);
        when(http.obtenerArea(1L)).thenReturn(area);

        return new ApplicationContextRunner()
                .withUserConfiguration(ValidadorAreaConfig.class)
                .withBean(AreasRpcClient.class, () -> rpc)
                .withBean(AreasClient.class, () -> http)
                .withBean(ReporteRepository.class, () -> reporteRepository)
                .withBean(CiudadanoRepository.class, () -> ciudadanoRepository)
                .withBean(ReporteEventPublisher.class, () -> mock(ReporteEventPublisher.class))
                .withBean(ReporteService.class);
    }

    private static ReporteRequest request() {
        ReporteRequest r = new ReporteRequest();
        r.setAreaVerdeId(1L);
        r.setDescripcion("Prueba de modo");
        r.setCategoria(CategoriaReporte.PODA);
        return r;
    }

    @Test
    void porDefectoValidaPorRabbit() {
        contexto().run(ctx -> {
            ctx.getBean(ReporteService.class).crearReporte(request(), "ana@example.com", "Ana");
            verify(rpc).obtenerArea(1L);
            verify(http, never()).obtenerArea(any());
        });
    }

    @Test
    void conModoHttpValidaConElClienteHttp() {
        contexto().withPropertyValues("app.areas.consulta-modo=http").run(ctx -> {
            ctx.getBean(ReporteService.class).crearReporte(request(), "ana@example.com", "Ana");
            verify(http).obtenerArea(1L);
            verify(rpc, never()).obtenerArea(any());
        });
    }

    @Test
    void unModoInvalidoImpideArrancar() {
        contexto().withPropertyValues("app.areas.consulta-modo=grpc").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).hasRootCauseMessage(
                    "app.areas.consulta-modo inválido: 'grpc' (valores: rabbit, http)");
        });
    }
}
