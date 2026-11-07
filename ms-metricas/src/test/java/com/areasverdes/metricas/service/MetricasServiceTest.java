package com.areasverdes.metricas.service;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.dto.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.entry;

class MetricasServiceTest {

    private static final Instant T0 = Instant.parse("2026-11-07T12:00:00Z");

    private RelojAjustable reloj;
    private List<Object> eventosPublicados;
    private MetricasService servicio;

    @BeforeEach
    void preparar() {
        reloj = new RelojAjustable(T0);
        eventosPublicados = new CopyOnWriteArrayList<>();
        servicio = new MetricasService(eventosPublicados::add, reloj);
    }

    private static ReporteKafkaEvent creado(long reporteId, long areaId, String categoria, Instant cuando) {
        return new ReporteKafkaEvent(UUID.randomUUID().toString(), ReporteKafkaEvent.REPORTE_CREADO, cuando, 1, "ms-reportes",
                reporteId, areaId, "Área " + areaId, categoria, null, "PENDIENTE");
    }

    private static ReporteKafkaEvent cambio(long reporteId, long areaId, String categoria, String anterior, String nuevo, Instant cuando) {
        return new ReporteKafkaEvent(UUID.randomUUID().toString(), ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, cuando, 1, "ms-reportes",
                reporteId, areaId, "Área " + areaId, categoria, anterior, nuevo);
    }

    private static MantenimientoKafkaEvent mantenimiento(long id, long areaId, String tipo) {
        return new MantenimientoKafkaEvent(UUID.randomUUID().toString(), tipo, T0, 1, "ms-areas", id, areaId,
                "Área " + areaId, LocalDate.of(2026, 11, 10), "Cuadrilla 1", List.of(1L));
    }

    @Test
    void agregaReportesPorEstadoCategoriaYArea() {
        servicio.procesarReporte(creado(1, 1, "BASURA", T0), KafkaTopicos.REPORTES_EVENTOS);
        servicio.procesarReporte(creado(2, 1, "PODA", T0), KafkaTopicos.REPORTES_EVENTOS);
        servicio.procesarReporte(creado(3, 2, "BASURA", T0), KafkaTopicos.REPORTES_EVENTOS);
        servicio.procesarReporte(cambio(1, 1, "BASURA", "PENDIENTE", "EN_REVISION", T0), KafkaTopicos.REPORTES_EVENTOS);

        MetricasGlobalesResponse metricas = servicio.metricasGlobales();

        assertThat(metricas.totalEventosProcesados()).isEqualTo(4);
        assertThat(metricas.reportesTotales()).isEqualTo(3);
        assertThat(metricas.reportesPorEstado()).containsOnly(entry("PENDIENTE", 2L), entry("EN_REVISION", 1L));
        assertThat(metricas.reportesPorCategoria()).containsOnly(entry("BASURA", 2L), entry("PODA", 1L));
        assertThat(metricas.reportesPorArea()).containsOnly(entry(1L, 2L), entry(2L, 1L));
        assertThat(metricas.eventosPorTipo()).containsOnly(
                entry(ReporteKafkaEvent.REPORTE_CREADO, 3L), entry(ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, 1L));
        assertThat(metricas.ultimoEvento().tipo()).isEqualTo(ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO);
        assertThat(metricas.ultimoEvento().topico()).isEqualTo(KafkaTopicos.REPORTES_EVENTOS);
        assertThat(metricas.eventosReportes()).isEqualTo(4);
        assertThat(metricas.eventosMantenimientos()).isZero();
        assertThat(metricas.areas()).extracting(MetricasAreaSnapshot::areaVerdeId).containsExactly(1L, 2L);

        assertThat(servicio.metricasPorArea()).extracting(MetricasAreaResponse::areaVerdeId).containsExactly(1L, 2L);
        assertThat(eventosPublicados).hasSize(4).allMatch(e -> e instanceof MetricasActualizadasEvent);
    }

    @Test
    void descartaEventosDuplicadosPorEventId() {
        ReporteKafkaEvent evento = creado(10, 1, "OTRO", T0);

        assertThat(servicio.procesarReporte(evento, KafkaTopicos.REPORTES_EVENTOS)).isTrue();
        assertThat(servicio.procesarReporte(evento, KafkaTopicos.REPORTES_EVENTOS)).isFalse();

        MetricasGlobalesResponse metricas = servicio.metricasGlobales();
        assertThat(metricas.totalEventosProcesados()).isEqualTo(1);
        assertThat(metricas.eventosDuplicadosDescartados()).isEqualTo(1);
        assertThat(metricas.reportesTotales()).isEqualTo(1);
        assertThat(metricas.reportesPorEstado()).containsOnly(entry("PENDIENTE", 1L));
    }

    @Test
    void elCacheDeIdempotenciaEstaAcotado() {
        CacheIdempotencia cache = new CacheIdempotencia(3);
        assertThat(cache.registrar("a")).isTrue();
        assertThat(cache.registrar("b")).isTrue();
        assertThat(cache.registrar("c")).isTrue();
        assertThat(cache.registrar("a")).isFalse();
        assertThat(cache.registrar("d")).isTrue();

        assertThat(cache.tamano()).isEqualTo(3);
        // "b" era el menos usado recientemente: se olvidó y vuelve a contar como nuevo.
        assertThat(cache.registrar("b")).isTrue();
    }

    @Test
    void calculaElTiempoPromedioDeResolucion() {
        servicio.procesarReporte(creado(1, 1, "PODA", T0), KafkaTopicos.REPORTES_EVENTOS);
        servicio.procesarReporte(creado(2, 1, "PODA", T0), KafkaTopicos.REPORTES_EVENTOS);
        servicio.procesarReporte(cambio(1, 1, "PODA", "PENDIENTE", "RESUELTO", T0.plusSeconds(120)), KafkaTopicos.REPORTES_EVENTOS);
        servicio.procesarReporte(cambio(2, 1, "PODA", "PENDIENTE", "EN_REVISION", T0.plusSeconds(30)), KafkaTopicos.REPORTES_EVENTOS);
        servicio.procesarReporte(cambio(2, 1, "PODA", "EN_REVISION", "RESUELTO", T0.plusSeconds(360)), KafkaTopicos.REPORTES_EVENTOS);

        MetricasGlobalesResponse metricas = servicio.metricasGlobales();
        assertThat(metricas.tiempoPromedioResolucionSegundos()).isEqualTo(240.0);
        assertThat(metricas.reportesPorEstado()).containsOnly(entry("RESUELTO", 2L));
        assertThat(servicio.snapshotDeArea(1L)).get()
                .extracting(MetricasAreaSnapshot::tiempoPromedioResolucionSegundos).isEqualTo(240.0);
    }

    @Test
    void sinCreacionConocidaNoHayTiempoDeResolucion() {
        servicio.procesarReporte(cambio(5, 1, "OTRO", "EN_MANTENIMIENTO", "RESUELTO", T0), KafkaTopicos.REPORTES_EVENTOS);

        MetricasGlobalesResponse metricas = servicio.metricasGlobales();
        assertThat(metricas.tiempoPromedioResolucionSegundos()).isNull();
        assertThat(metricas.reportesTotales()).isEqualTo(1);
        assertThat(metricas.reportesPorEstado()).containsOnly(entry("RESUELTO", 1L));
    }

    @Test
    void cuentaEventosEnLaVentanaDeslizanteDe60Segundos() {
        servicio.procesarReporte(creado(1, 1, "BASURA", T0), KafkaTopicos.REPORTES_EVENTOS);
        servicio.procesarReporte(creado(2, 1, "BASURA", T0), KafkaTopicos.REPORTES_EVENTOS);
        reloj.avanzar(Duration.ofSeconds(30));
        servicio.procesarReporte(creado(3, 1, "BASURA", T0), KafkaTopicos.REPORTES_EVENTOS);
        assertThat(servicio.metricasGlobales().eventosPorMinuto()).isEqualTo(3);

        reloj.avanzar(Duration.ofSeconds(31));
        assertThat(servicio.metricasGlobales().eventosPorMinuto()).isEqualTo(1);

        reloj.avanzar(Duration.ofSeconds(60));
        MetricasGlobalesResponse metricas = servicio.metricasGlobales();
        assertThat(metricas.eventosPorMinuto()).isZero();
        assertThat(metricas.totalEventosProcesados()).isEqualTo(3);
    }

    @Test
    void sigueElCicloDeVidaDeLosMantenimientos() {
        servicio.procesarMantenimiento(mantenimiento(1, 1, MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO), KafkaTopicos.MANTENIMIENTOS_EVENTOS);
        servicio.procesarMantenimiento(mantenimiento(2, 1, MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO), KafkaTopicos.MANTENIMIENTOS_EVENTOS);
        servicio.procesarMantenimiento(mantenimiento(3, 2, MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO), KafkaTopicos.MANTENIMIENTOS_EVENTOS);
        servicio.procesarMantenimiento(mantenimiento(1, 1, MantenimientoKafkaEvent.MANTENIMIENTO_INICIADO), KafkaTopicos.MANTENIMIENTOS_EVENTOS);
        servicio.procesarMantenimiento(mantenimiento(2, 1, MantenimientoKafkaEvent.MANTENIMIENTO_INICIADO), KafkaTopicos.MANTENIMIENTOS_EVENTOS);
        servicio.procesarMantenimiento(mantenimiento(2, 1, MantenimientoKafkaEvent.MANTENIMIENTO_COMPLETADO), KafkaTopicos.MANTENIMIENTOS_EVENTOS);

        MetricasGlobalesResponse metricas = servicio.metricasGlobales();
        assertThat(metricas.mantenimientosProgramados()).isEqualTo(1);
        assertThat(metricas.mantenimientosEnCurso()).isEqualTo(1);
        assertThat(metricas.mantenimientosCompletados()).isEqualTo(1);

        MetricasAreaSnapshot snapshot = servicio.snapshotDeArea(1L).orElseThrow();
        assertThat(snapshot.mantenimientosEnCurso()).isEqualTo(1);
        assertThat(snapshot.mantenimientosCompletados()).isEqualTo(1);
        assertThat(snapshot.areaNombre()).isEqualTo("Área 1");
        assertThat(snapshot.actualizadoEn()).isEqualTo(T0);
        assertThat(servicio.snapshotDeArea(99L)).isEmpty();
    }

    @Test
    void registraLosMensajesDelDlt() {
        for (int i = 0; i < MetricasService.MAX_MENSAJES_DLT_RECIENTES + 5; i++) {
            servicio.registrarMensajeDlt(new MensajeDlt(KafkaTopicos.REPORTES_EVENTOS_DLT, KafkaTopicos.REPORTES_EVENTOS,
                    0, (long) i, KafkaTopicos.GRUPO_METRICAS, "1", "DeserializationException", "JSON inválido", "{roto", T0));
        }
        MetricasGlobalesResponse metricas = servicio.metricasGlobales();
        assertThat(metricas.eventosDlt()).isEqualTo(MetricasService.MAX_MENSAJES_DLT_RECIENTES + 5);
        assertThat(metricas.eventosDltPorGrupo())
                .containsOnly(entry(KafkaTopicos.GRUPO_METRICAS, MetricasService.MAX_MENSAJES_DLT_RECIENTES + 5L));
        assertThat(metricas.ultimosMensajesDlt()).hasSize(MetricasService.MAX_MENSAJES_DLT_RECIENTES);
        assertThat(metricas.ultimosMensajesDlt().get(0).offsetOriginal()).isEqualTo(MetricasService.MAX_MENSAJES_DLT_RECIENTES + 4L);
    }

    @Test
    void esSeguroConVariosHilosALaVez() throws Exception {
        int hilos = 8;
        int eventosPorHilo = 500;
        ExecutorService ejecutor = Executors.newFixedThreadPool(hilos);
        List<Future<?>> tareas = new ArrayList<>();
        for (int h = 0; h < hilos; h++) {
            int hilo = h;
            tareas.add(ejecutor.submit(() -> {
                for (int i = 0; i < eventosPorHilo; i++) {
                    long reporteId = hilo * 10_000L + i;
                    servicio.procesarReporte(creado(reporteId, 1 + (i % 5), "BASURA", T0), KafkaTopicos.REPORTES_EVENTOS);
                    servicio.procesarMantenimiento(mantenimiento(reporteId, 1 + (i % 5),
                            MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO), KafkaTopicos.MANTENIMIENTOS_EVENTOS);
                }
            }));
        }
        for (Future<?> tarea : tareas) {
            tarea.get();
        }
        ejecutor.shutdown();

        MetricasGlobalesResponse metricas = servicio.metricasGlobales();
        long esperado = (long) hilos * eventosPorHilo;
        assertThat(metricas.totalEventosProcesados()).isEqualTo(esperado * 2);
        assertThat(metricas.reportesTotales()).isEqualTo(esperado);
        assertThat(metricas.reportesPorEstado()).containsOnly(entry("PENDIENTE", esperado));
        assertThat(metricas.mantenimientosProgramados()).isEqualTo(esperado);
    }

    // ------------------------------------------------------------------ DLT por grupo

    @Test
    void lasCopiasDelDltDeOtrosGruposNoSeCuentanComoPropias() {
        servicio.registrarMensajeDlt(new MensajeDlt(KafkaTopicos.REPORTES_EVENTOS_DLT, KafkaTopicos.REPORTES_EVENTOS,
                0, 1L, KafkaTopicos.GRUPO_METRICAS, "1", "x", "y", "{roto", T0));
        servicio.registrarMensajeDlt(new MensajeDlt(KafkaTopicos.REPORTES_EVENTOS_DLT, KafkaTopicos.REPORTES_EVENTOS,
                0, 1L, "areas-reportes-sync", "1", "x", "y", "{roto", T0));

        MetricasGlobalesResponse metricas = servicio.metricasGlobales();
        assertThat(metricas.eventosDlt()).isEqualTo(1);
        assertThat(metricas.eventosDltPorGrupo())
                .containsOnly(entry(KafkaTopicos.GRUPO_METRICAS, 1L), entry("areas-reportes-sync", 1L));
        assertThat(metricas.ultimosMensajesDlt()).hasSize(2);
    }

    // ------------------------------------------------------------------ idempotencia

    @Test
    void unEventoQueFallaNoQuedaMarcadoComoDuplicado() {
        // Un tipo de mantenimiento fuera del switch lanza IllegalArgumentException al aplicarse.
        MantenimientoKafkaEvent roto = new MantenimientoKafkaEvent("evt-fijo", "MANTENIMIENTO_RARO", T0, 1, "ms-areas",
                1L, 1L, "Área 1", null, null, List.of());
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> servicio.procesarMantenimiento(roto, KafkaTopicos.MANTENIMIENTOS_EVENTOS))
                .isInstanceOf(IllegalArgumentException.class);

        MantenimientoKafkaEvent reintento = new MantenimientoKafkaEvent("evt-fijo",
                MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO, T0, 1, "ms-areas", 1L, 1L, "Área 1", null, null, List.of());
        assertThat(servicio.procesarMantenimiento(reintento, KafkaTopicos.MANTENIMIENTOS_EVENTOS)).isTrue();
        assertThat(servicio.procesarMantenimiento(reintento, KafkaTopicos.MANTENIMIENTOS_EVENTOS)).isFalse();
        assertThat(servicio.metricasGlobales().mantenimientosProgramados()).isEqualTo(1);
    }

    // ------------------------------------------------------------------ tópico compactado y propiedad

    private static MetricasAreaSnapshot snapshot(long areaId, long totales, java.util.Map<String, Long> porEstado,
                                                 long enCurso, long completados, Double promedio) {
        return new MetricasAreaSnapshot(areaId, "Área " + areaId, totales, porEstado, java.util.Map.of("PODA", totales),
                enCurso, completados, promedio, T0);
    }

    @Test
    void trasUnReinicioLaParteSeSiembraDesdeElSnapshotYNoSeTrunca() {
        // 1000 reportes ya contados antes del reinicio (último snapshot del tópico compactado).
        servicio.registrarSnapshotPublicado(snapshot(1, 1000, java.util.Map.of("PENDIENTE", 400L, "RESUELTO", 600L),
                3, 7, 120.0));

        servicio.procesarReporte(creado(5000, 1, "PODA", T0), KafkaTopicos.REPORTES_EVENTOS);

        MetricasAreaSnapshot publicado = servicio.snapshotDeArea(1L).orElseThrow();
        assertThat(publicado.reportesTotales()).isEqualTo(1001);
        assertThat(publicado.reportesPorEstado()).containsOnly(entry("PENDIENTE", 401L), entry("RESUELTO", 600L));
        assertThat(publicado.mantenimientosEnCurso()).isEqualTo(3);
        assertThat(publicado.mantenimientosCompletados()).isEqualTo(7);
        assertThat(publicado.tiempoPromedioResolucionSegundos()).isEqualTo(120.0);
    }

    @Test
    void unCambioDeEstadoDeUnReporteSembradoNoLoCuentaDosVeces() {
        servicio.registrarSnapshotPublicado(snapshot(1, 10, java.util.Map.of("PENDIENTE", 10L), 2, 0, null));

        servicio.procesarReporte(cambio(77, 1, "PODA", "PENDIENTE", "RESUELTO", T0), KafkaTopicos.REPORTES_EVENTOS);
        servicio.procesarMantenimiento(mantenimiento(55, 1, MantenimientoKafkaEvent.MANTENIMIENTO_COMPLETADO),
                KafkaTopicos.MANTENIMIENTOS_EVENTOS);

        MetricasAreaSnapshot publicado = servicio.snapshotDeArea(1L).orElseThrow();
        assertThat(publicado.reportesTotales()).isEqualTo(10);
        assertThat(publicado.reportesPorEstado()).containsOnly(entry("PENDIENTE", 9L), entry("RESUELTO", 1L));
        assertThat(publicado.mantenimientosEnCurso()).isEqualTo(1);
        assertThat(publicado.mantenimientosCompletados()).isEqualTo(1);
    }

    @Test
    void cadaInstanciaPublicaSoloSuParteYTomaLaOtraDelTopico() {
        // Esta instancia es dueña de los reportes del área 1, pero no de sus mantenimientos.
        servicio.usarPropiedadAreas((parte, area) -> parte == ParteMetricas.REPORTES);
        servicio.procesarReporte(creado(1, 1, "PODA", T0), KafkaTopicos.REPORTES_EVENTOS);
        servicio.procesarMantenimiento(mantenimiento(9, 1, MantenimientoKafkaEvent.MANTENIMIENTO_INICIADO),
                KafkaTopicos.MANTENIMIENTOS_EVENTOS);
        // La otra instancia (dueña de los mantenimientos) publicó 4 en curso y una parte de reportes vieja.
        servicio.registrarSnapshotPublicado(snapshot(1, 0, java.util.Map.of(), 4, 2, null));

        MetricasAreaSnapshot publicado = servicio.snapshotDeArea(1L).orElseThrow();
        assertThat(publicado.reportesTotales()).isEqualTo(1);
        assertThat(publicado.reportesPorEstado()).containsOnly(entry("PENDIENTE", 1L));
        assertThat(publicado.mantenimientosEnCurso()).isEqualTo(4);
        assertThat(publicado.mantenimientosCompletados()).isEqualTo(2);
        // Como su parte de reportes venía vieja en el snapshot ajeno, se pide republicar el área.
        assertThat(eventosPublicados).contains(new MetricasActualizadasEvent(1L));

        // Un área de la que no es dueña de ninguna parte no se publica desde esta instancia.
        servicio.usarPropiedadAreas((parte, area) -> false);
        assertThat(servicio.snapshotDeArea(1L)).isEmpty();
        // Pero la vista global (panel) la sigue mostrando desde el tópico.
        assertThat(servicio.metricasGlobales().areas()).extracting(MetricasAreaSnapshot::mantenimientosEnCurso)
                .containsExactly(4L);
    }

    @Test
    void alCederLaParteDejaDePublicarlaYAlAsumirlaLaSiembraDelSnapshot() {
        servicio.procesarReporte(creado(1, 1, "PODA", T0), KafkaTopicos.REPORTES_EVENTOS);
        assertThat(servicio.areasConParte(ParteMetricas.REPORTES, area -> true)).containsExactly(1L);

        servicio.cederParte(ParteMetricas.REPORTES, area -> true);
        assertThat(servicio.snapshotDeArea(1L)).isEmpty();
        assertThat(servicio.metricasPorArea()).isEmpty();

        // El dueño siguiente lo había publicado con 5 reportes: al asumir la parte se siembra con eso.
        servicio.registrarSnapshotPublicado(snapshot(1, 5, java.util.Map.of("PENDIENTE", 5L), 0, 0, null));
        servicio.asumirParte(ParteMetricas.REPORTES, area -> true);
        assertThat(servicio.snapshotDeArea(1L).orElseThrow().reportesTotales()).isEqualTo(5);
    }
}
