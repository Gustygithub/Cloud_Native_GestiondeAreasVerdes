package com.areasverdes.metricas.service;

import com.areasverdes.metricas.dto.MantenimientoKafkaEvent;
import com.areasverdes.metricas.dto.MetricasAreaSnapshot;
import com.areasverdes.metricas.dto.ReporteKafkaEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.HashMap;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Métricas acumuladas de UN área verde. Todos los métodos son synchronized: los eventos de un
 * área llegan en orden por su partición, pero el listener de reportes y el de mantenimientos
 * corren en hilos distintos y pueden tocar la misma área a la vez.
 * <p>
 * Tiene dos partes independientes ({@link ParteMetricas}): reportes y mantenimientos. Cada parte se puede
 * "sembrar" desde el último snapshot del tópico compactado (al recibir la partición en un rebalanceo o al
 * reiniciar) y "ceder" (al perder la partición). Una parte sembrada no conoce el estado individual de cada
 * reporte/mantenimiento, solo los totales; para no contar dos veces los reportes que ya venían en el
 * snapshot, un cambio de estado de un reporte desconocido se descuenta de esa "base" sembrada.
 */
class AreaMetricas {

    static final String RESUELTO = "RESUELTO";
    static final String CATEGORIA_POR_DEFECTO = "OTRO";
    static final String MANT_PROGRAMADO = "PROGRAMADO";
    static final String MANT_EN_CURSO = "EN_CURSO";
    static final String MANT_COMPLETADO = "COMPLETADO";

    /** Tope de reportes/mantenimientos recordados por área (LRU) para mantener la memoria acotada. */
    static final int MAX_SEGUIDOS_POR_AREA = 20_000;

    private record EstadoReporte(String estado, Instant creadoEn, String categoria) {
    }

    private final Long areaVerdeId;
    private String areaNombre;
    private long reportesTotales;
    private final Map<String, Long> reportesPorEstado = new TreeMap<>();
    private final Map<String, Long> reportesPorCategoria = new TreeMap<>();
    private final Map<String, Long> mantenimientosPorEstado = new TreeMap<>();
    private final Map<Long, EstadoReporte> reportes = lru();
    private final Map<Long, String> mantenimientos = lru();
    private double sumaSegundosResolucion;
    private long reportesResueltosConTiempo;
    private long eventosProcesados;
    private Instant actualizadoEn;
    /** true si la parte tiene datos propios (eventos aplicados o sembrada desde un snapshot). */
    private boolean reportesInicializados;
    private boolean mantenimientosInicializados;
    /** Reportes por estado que venían en el snapshot sembrado y aún no se han visto en un evento. */
    private final Map<String, Long> baseReportesPorEstado = new HashMap<>();
    /** Mantenimientos en curso que venían en el snapshot sembrado y aún no se han visto en un evento. */
    private long baseMantenimientosEnCurso;

    AreaMetricas(Long areaVerdeId) {
        this.areaVerdeId = areaVerdeId;
    }

    synchronized void aplicarReporte(ReporteKafkaEvent evento, Instant ahora) {
        actualizarNombre(evento.areaNombre());
        String estadoNuevo = normalizar(evento.estadoNuevo());
        EstadoReporte previo = reportes.get(evento.reporteId());
        boolean esCreacion = ReporteKafkaEvent.REPORTE_CREADO.equals(evento.tipo());

        String categoria;
        Instant creadoEn;
        String estadoPrevio;
        String anterior = evento.estadoAnterior() == null || evento.estadoAnterior().isBlank()
                ? null : normalizar(evento.estadoAnterior());
        if (previo == null && !esCreacion && anterior != null && consumirBaseReporte(anterior)) {
            // Reporte que ya venía contado en el snapshot sembrado: no se suma de nuevo al total ni a la
            // categoría, solo se mueve de estado. Su fecha de creación no se conoce (no aporta al tiempo medio).
            categoria = evento.categoria() == null || evento.categoria().isBlank()
                    ? CATEGORIA_POR_DEFECTO : normalizar(evento.categoria());
            creadoEn = null;
            estadoPrevio = anterior;
            decrementar(reportesPorEstado, estadoPrevio);
        } else if (previo == null) {
            // Primera vez que se ve este reporte (CREADO, o un cambio de estado de un reporte anterior al arranque).
            reportesTotales++;
            categoria = evento.categoria() == null || evento.categoria().isBlank()
                    ? CATEGORIA_POR_DEFECTO : normalizar(evento.categoria());
            incrementar(reportesPorCategoria, categoria);
            creadoEn = esCreacion ? evento.occurredAt() : null;
            estadoPrevio = null;
        } else {
            categoria = previo.categoria();
            creadoEn = previo.creadoEn() != null ? previo.creadoEn() : (esCreacion ? evento.occurredAt() : null);
            estadoPrevio = previo.estado();
            decrementar(reportesPorEstado, estadoPrevio);
        }
        incrementar(reportesPorEstado, estadoNuevo);

        // Tiempo de resolución: desde REPORTE_CREADO hasta que el reporte pasa a RESUELTO.
        if (RESUELTO.equals(estadoNuevo) && !RESUELTO.equals(estadoPrevio) && creadoEn != null) {
            long millis = Duration.between(creadoEn, evento.occurredAt()).toMillis();
            sumaSegundosResolucion += Math.max(0, millis) / 1000.0;
            reportesResueltosConTiempo++;
        }
        reportes.put(evento.reporteId(), new EstadoReporte(estadoNuevo, creadoEn, categoria));
        reportesInicializados = true;
        registrarProcesado(ahora);
    }

    synchronized void aplicarMantenimiento(MantenimientoKafkaEvent evento, Instant ahora) {
        actualizarNombre(evento.areaNombre());
        String estadoNuevo = switch (evento.tipo()) {
            case MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO -> MANT_PROGRAMADO;
            case MantenimientoKafkaEvent.MANTENIMIENTO_INICIADO -> MANT_EN_CURSO;
            case MantenimientoKafkaEvent.MANTENIMIENTO_COMPLETADO -> MANT_COMPLETADO;
            default -> throw new IllegalArgumentException("Tipo de mantenimiento desconocido: " + evento.tipo());
        };
        String previo = mantenimientos.get(evento.mantenimientoId());
        if (previo == null && MANT_COMPLETADO.equals(estadoNuevo) && baseMantenimientosEnCurso > 0) {
            // Mantenimiento que el snapshot sembrado ya contaba como en curso.
            baseMantenimientosEnCurso--;
            previo = MANT_EN_CURSO;
        }
        if (!Objects.equals(previo, estadoNuevo)) {
            decrementar(mantenimientosPorEstado, previo);
            incrementar(mantenimientosPorEstado, estadoNuevo);
            mantenimientos.put(evento.mantenimientoId(), estadoNuevo);
        }
        mantenimientosInicializados = true;
        registrarProcesado(ahora);
    }

    /**
     * Reemplaza una parte con el contenido de un snapshot del tópico compactado (o la vacía si es null).
     * Se usa al recibir la partición de esa parte: el dueño anterior dejó su último estado en el snapshot.
     */
    synchronized void sembrar(ParteMetricas parte, MetricasAreaSnapshot snapshot) {
        if (snapshot != null) {
            actualizarNombre(snapshot.areaNombre());
            if (actualizadoEn == null || (snapshot.actualizadoEn() != null && snapshot.actualizadoEn().isAfter(actualizadoEn))) {
                actualizadoEn = snapshot.actualizadoEn();
            }
        }
        if (parte == ParteMetricas.REPORTES) {
            reportes.clear();
            reportesPorEstado.clear();
            reportesPorCategoria.clear();
            baseReportesPorEstado.clear();
            reportesTotales = 0;
            sumaSegundosResolucion = 0;
            reportesResueltosConTiempo = 0;
            reportesInicializados = snapshot != null;
            if (snapshot != null) {
                reportesTotales = snapshot.reportesTotales();
                copiarPositivos(snapshot.reportesPorEstado(), reportesPorEstado);
                copiarPositivos(snapshot.reportesPorCategoria(), reportesPorCategoria);
                baseReportesPorEstado.putAll(reportesPorEstado);
                if (snapshot.tiempoPromedioResolucionSegundos() != null) {
                    // El snapshot trae solo el promedio: se pondera con los reportes RESUELTO (aproximación).
                    reportesResueltosConTiempo = Math.max(1, reportesPorEstado.getOrDefault(RESUELTO, 0L));
                    sumaSegundosResolucion = snapshot.tiempoPromedioResolucionSegundos() * reportesResueltosConTiempo;
                }
            }
        } else {
            mantenimientos.clear();
            mantenimientosPorEstado.clear();
            baseMantenimientosEnCurso = 0;
            mantenimientosInicializados = snapshot != null;
            if (snapshot != null) {
                if (snapshot.mantenimientosEnCurso() > 0) {
                    mantenimientosPorEstado.put(MANT_EN_CURSO, snapshot.mantenimientosEnCurso());
                }
                if (snapshot.mantenimientosCompletados() > 0) {
                    mantenimientosPorEstado.put(MANT_COMPLETADO, snapshot.mantenimientosCompletados());
                }
                baseMantenimientosEnCurso = snapshot.mantenimientosEnCurso();
            }
        }
    }

    /** Descarta una parte (se perdió su partición: el nuevo dueño la siembra desde el snapshot). */
    synchronized void ceder(ParteMetricas parte) {
        sembrar(parte, null);
    }

    synchronized boolean inicializada(ParteMetricas parte) {
        return parte == ParteMetricas.REPORTES ? reportesInicializados : mantenimientosInicializados;
    }

    /** true si la parte local coincide con la que trae el snapshot (no hace falta republicar). */
    synchronized boolean coincide(ParteMetricas parte, MetricasAreaSnapshot snapshot) {
        Vista vista = vista();
        if (parte == ParteMetricas.REPORTES) {
            return vista.reportesTotales() == snapshot.reportesTotales()
                    && vista.reportesPorEstado().equals(sinNulos(snapshot.reportesPorEstado()))
                    && vista.reportesPorCategoria().equals(sinNulos(snapshot.reportesPorCategoria()))
                    && mismoPromedio(vista.tiempoPromedioResolucionSegundos(), snapshot.tiempoPromedioResolucionSegundos());
        }
        return vista.mantenimientosEnCurso() == snapshot.mantenimientosEnCurso()
                && vista.mantenimientosCompletados() == snapshot.mantenimientosCompletados();
    }

    synchronized Vista vista() {
        return new Vista(areaVerdeId, areaNombre, reportesTotales,
                Map.copyOf(reportesPorEstado), Map.copyOf(reportesPorCategoria),
                mantenimientosPorEstado.getOrDefault(MANT_PROGRAMADO, 0L),
                mantenimientosPorEstado.getOrDefault(MANT_EN_CURSO, 0L),
                mantenimientosPorEstado.getOrDefault(MANT_COMPLETADO, 0L),
                sumaSegundosResolucion, reportesResueltosConTiempo, eventosProcesados, actualizadoEn,
                reportesInicializados, mantenimientosInicializados);
    }

    /** Copia inmutable y consistente de las métricas del área (tomada bajo el lock). */
    record Vista(Long areaVerdeId, String areaNombre, long reportesTotales,
                 Map<String, Long> reportesPorEstado, Map<String, Long> reportesPorCategoria,
                 long mantenimientosProgramados, long mantenimientosEnCurso, long mantenimientosCompletados,
                 double sumaSegundosResolucion, long reportesResueltosConTiempo,
                 long eventosProcesados, Instant actualizadoEn,
                 boolean reportesInicializados, boolean mantenimientosInicializados) {

        Double tiempoPromedioResolucionSegundos() {
            return reportesResueltosConTiempo == 0 ? null : sumaSegundosResolucion / reportesResueltosConTiempo;
        }

        boolean tieneDatos() {
            return reportesInicializados || mantenimientosInicializados;
        }

        boolean inicializada(ParteMetricas parte) {
            return parte == ParteMetricas.REPORTES ? reportesInicializados : mantenimientosInicializados;
        }
    }

    private boolean consumirBaseReporte(String estado) {
        Long pendientes = baseReportesPorEstado.get(estado);
        if (pendientes == null || pendientes <= 0) {
            return false;
        }
        if (pendientes == 1) {
            baseReportesPorEstado.remove(estado);
        } else {
            baseReportesPorEstado.put(estado, pendientes - 1);
        }
        return true;
    }

    private static void copiarPositivos(Map<String, Long> origen, Map<String, Long> destino) {
        if (origen != null) {
            origen.forEach((clave, valor) -> {
                if (clave != null && valor != null && valor > 0) {
                    destino.put(clave, valor);
                }
            });
        }
    }

    private static Map<String, Long> sinNulos(Map<String, Long> mapa) {
        Map<String, Long> limpio = new TreeMap<>();
        copiarPositivos(mapa, limpio);
        return limpio;
    }

    private static boolean mismoPromedio(Double a, Double b) {
        if (a == null || b == null) {
            return a == null && b == null;
        }
        return Math.abs(a - b) < 1e-6;
    }

    private void registrarProcesado(Instant ahora) {
        eventosProcesados++;
        actualizadoEn = ahora;
    }

    private void actualizarNombre(String nombre) {
        if (nombre != null && !nombre.isBlank()) {
            areaNombre = nombre;
        }
    }

    private static String normalizar(String valor) {
        return valor.trim().toUpperCase();
    }

    private static void incrementar(Map<String, Long> mapa, String clave) {
        mapa.merge(clave, 1L, Long::sum);
    }

    private static void decrementar(Map<String, Long> mapa, String clave) {
        if (clave == null) {
            return;
        }
        mapa.computeIfPresent(clave, (k, v) -> v <= 1 ? null : v - 1);
    }

    private static <V> Map<Long, V> lru() {
        return new LinkedHashMap<>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Long, V> masAntiguo) {
                return size() > MAX_SEGUIDOS_POR_AREA;
            }
        };
    }
}
