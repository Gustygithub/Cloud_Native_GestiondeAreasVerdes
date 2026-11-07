package com.areasverdes.metricas.service;

import com.areasverdes.metricas.dto.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Predicate;

import static com.areasverdes.metricas.config.KafkaTopicos.GRUPO_METRICAS;

/**
 * Dominio de ms-metricas: agrega en memoria los eventos de Kafka (reportes y mantenimientos) y
 * calcula métricas en tiempo real. Es thread-safe: lo invocan varios hilos de listener a la vez
 * (concurrency 3 por tópico).
 * <p>
 * No tiene base de datos. El estado durable es el tópico compactado {@code areasverdes.metricas.area}:
 * {@code TablaSnapshotsMetricas} lo lee completo al arrancar (antes de iniciar los listeners) y lo sigue
 * leyendo después; sus snapshots llegan por {@link #registrarSnapshotPublicado}. Cuando esta instancia
 * recibe una partición, la parte correspondiente de cada área se siembra con ese snapshot
 * ({@link #asumirParte}) y sobre ella se aplican los eventos desde el offset confirmado; cuando la pierde,
 * publica su último estado y la descarta ({@link #cederParte}). Así un reinicio no trunca las métricas
 * y, con varias instancias del grupo, cada parte de un área tiene un único dueño que la publica
 * (ver {@link #snapshotDeArea}).
 * <p>
 * Límites (documentados): la parte sembrada conoce totales, no el estado de cada reporte, así que el
 * tiempo medio de resolución se pondera de forma aproximada; y un evento procesado cuyo offset no alcanzó
 * a confirmarse antes de un rebalanceo se re-entrega al nuevo dueño (at-least-once) y puede contarse dos veces.
 */
@Service
public class MetricasService {

    private static final Logger log = LoggerFactory.getLogger(MetricasService.class);

    /** Cantidad de eventId recordados para descartar re-entregas (at-least-once). */
    static final int CAPACIDAD_IDEMPOTENCIA = 10_000;
    static final int VENTANA_SEGUNDOS = 60;
    static final int MAX_MENSAJES_DLT_RECIENTES = 10;
    static final String GRUPO_DESCONOCIDO = "desconocido";

    private final ApplicationEventPublisher publicadorEventos;
    private final Clock reloj;

    private final ConcurrentHashMap<Long, AreaMetricas> areas = new ConcurrentHashMap<>();
    /** Último snapshot publicado por área en el tópico compactado (de cualquier instancia, incluida esta). */
    private final ConcurrentHashMap<Long, MetricasAreaSnapshot> ultimosSnapshots = new ConcurrentHashMap<>();
    private volatile PropiedadAreas propiedad = PropiedadAreas.TODAS;
    private final CacheIdempotencia procesados = new CacheIdempotencia(CAPACIDAD_IDEMPOTENCIA);
    private final VentanaDeslizante ventana = new VentanaDeslizante(VENTANA_SEGUNDOS);
    private final LongAdder totalProcesados = new LongAdder();
    private final LongAdder duplicadosDescartados = new LongAdder();
    private final LongAdder mensajesDlt = new LongAdder();
    private final ConcurrentHashMap<String, LongAdder> mensajesDltPorGrupo = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, LongAdder> eventosPorTipo = new ConcurrentHashMap<>();
    private final AtomicReference<UltimoEvento> ultimoEvento = new AtomicReference<>();
    private final Deque<MensajeDlt> ultimosDlt = new ArrayDeque<>();

    @Autowired
    public MetricasService(ApplicationEventPublisher publicadorEventos) {
        this(publicadorEventos, Clock.systemUTC());
    }

    public MetricasService(ApplicationEventPublisher publicadorEventos, Clock reloj) {
        this.publicadorEventos = publicadorEventos;
        this.reloj = reloj;
    }

    /**
     * Aplica un evento de reporte (ya validado por el listener).
     *
     * @return true si se procesó; false si era un duplicado (eventId ya visto) y se descartó
     */
    public boolean procesarReporte(ReporteKafkaEvent evento, String topico) {
        return procesar(evento.eventId(), evento.tipo(), evento.areaVerdeId(), evento.origen(),
                evento.occurredAt(), topico, (area, ahora) -> area.aplicarReporte(evento, ahora));
    }

    /**
     * Aplica un evento de mantenimiento (ya validado por el listener).
     *
     * @return true si se procesó; false si era un duplicado y se descartó
     */
    public boolean procesarMantenimiento(MantenimientoKafkaEvent evento, String topico) {
        return procesar(evento.eventId(), evento.tipo(), evento.areaVerdeId(), evento.origen(),
                evento.occurredAt(), topico, (area, ahora) -> area.aplicarMantenimiento(evento, ahora));
    }

    /**
     * Registra un mensaje leído de un DLT (se guardan los últimos para mostrarlos en el panel). Solo se
     * cuentan en {@code eventosDlt} los que rechazó este grupo (o sin header de grupo): las copias que dejan
     * otros grupos del mismo tópico se cuentan aparte en {@code eventosDltPorGrupo}.
     */
    public void registrarMensajeDlt(MensajeDlt mensaje) {
        String grupo = mensaje.grupoOriginal() == null || mensaje.grupoOriginal().isBlank()
                ? GRUPO_DESCONOCIDO : mensaje.grupoOriginal();
        mensajesDltPorGrupo.computeIfAbsent(grupo, g -> new LongAdder()).increment();
        if (GRUPO_METRICAS.equals(grupo) || GRUPO_DESCONOCIDO.equals(grupo)) {
            mensajesDlt.increment();
        }
        synchronized (ultimosDlt) {
            ultimosDlt.addFirst(mensaje);
            while (ultimosDlt.size() > MAX_MENSAJES_DLT_RECIENTES) {
                ultimosDlt.removeLast();
            }
        }
        publicadorEventos.publishEvent(new MetricasActualizadasEvent(null));
    }

    public MetricasGlobalesResponse metricasGlobales() {
        Instant ahora = reloj.instant();
        List<AreaMetricas.Vista> vistas = vistas();

        long reportesTotales = 0;
        long programados = 0;
        long enCurso = 0;
        long completados = 0;
        double sumaResolucion = 0;
        long resueltosConTiempo = 0;
        Map<String, Long> porEstado = new TreeMap<>();
        Map<String, Long> porCategoria = new TreeMap<>();
        Map<Long, Long> porArea = new TreeMap<>();
        for (AreaMetricas.Vista vista : vistas) {
            reportesTotales += vista.reportesTotales();
            programados += vista.mantenimientosProgramados();
            enCurso += vista.mantenimientosEnCurso();
            completados += vista.mantenimientosCompletados();
            sumaResolucion += vista.sumaSegundosResolucion();
            resueltosConTiempo += vista.reportesResueltosConTiempo();
            vista.reportesPorEstado().forEach((estado, cantidad) -> porEstado.merge(estado, cantidad, Long::sum));
            vista.reportesPorCategoria().forEach((categoria, cantidad) -> porCategoria.merge(categoria, cantidad, Long::sum));
            porArea.put(vista.areaVerdeId(), vista.reportesTotales());
        }

        Map<String, Long> porTipo = new TreeMap<>();
        eventosPorTipo.forEach((tipo, contador) -> porTipo.put(tipo, contador.sum()));
        long eventosReportes = porTipo.entrySet().stream()
                .filter(e -> e.getKey().startsWith("REPORTE_")).mapToLong(Map.Entry::getValue).sum();
        long eventosMantenimientos = porTipo.entrySet().stream()
                .filter(e -> e.getKey().startsWith("MANTENIMIENTO_")).mapToLong(Map.Entry::getValue).sum();

        List<MensajeDlt> dltRecientes;
        synchronized (ultimosDlt) {
            dltRecientes = List.copyOf(ultimosDlt);
        }
        Map<String, Long> dltPorGrupo = new TreeMap<>();
        mensajesDltPorGrupo.forEach((grupo, contador) -> dltPorGrupo.put(grupo, contador.sum()));

        List<MetricasAreaSnapshot> snapshots = areasConocidas().stream().sorted()
                .map(id -> vistaGlobal(id, false))
                .flatMap(Optional::stream)
                .toList();

        return new MetricasGlobalesResponse(
                totalProcesados.sum(), duplicadosDescartados.sum(), ventana.total(ahora),
                eventosReportes, eventosMantenimientos, porTipo,
                reportesTotales, porEstado, porCategoria, porArea,
                programados, enCurso, completados,
                resueltosConTiempo == 0 ? null : sumaResolucion / resueltosConTiempo,
                mensajesDlt.sum(), dltPorGrupo, dltRecientes, ultimoEvento.get(), snapshots, ahora);
    }

    public List<MetricasAreaResponse> metricasPorArea() {
        return vistas().stream()
                .map(vista -> new MetricasAreaResponse(vista.areaVerdeId(), vista.areaNombre(), vista.reportesTotales(),
                        vista.reportesPorEstado(), vista.reportesPorCategoria(),
                        vista.mantenimientosProgramados(), vista.mantenimientosEnCurso(), vista.mantenimientosCompletados(),
                        vista.tiempoPromedioResolucionSegundos(), vista.eventosProcesados(), vista.actualizadoEn()))
                .toList();
    }

    /**
     * Snapshot de un área para el tópico compactado. Solo lo publica la instancia dueña de alguna parte con
     * datos: la parte propia sale del estado local y la otra del último snapshot del tópico (la escribe su
     * propio dueño). Vacío si esta instancia no es dueña de ninguna parte del área o no tiene datos de ella.
     */
    public Optional<MetricasAreaSnapshot> snapshotDeArea(Long areaVerdeId) {
        return vistaGlobal(areaVerdeId, true);
    }

    /** Instala quién es dueño de cada parte (lo hace la integración Kafka al arrancar). */
    public void usarPropiedadAreas(PropiedadAreas nuevaPropiedad) {
        this.propiedad = nuevaPropiedad == null ? PropiedadAreas.TODAS : nuevaPropiedad;
    }

    /**
     * Recibe un snapshot leído del tópico compactado. Si esta instancia es dueña de una parte del área y no
     * tenía datos propios, la siembra con él; si los tenía y difieren (otra instancia publicó con una versión
     * vieja de la parte propia), se marca el área para volver a publicar el valor correcto.
     */
    public void registrarSnapshotPublicado(MetricasAreaSnapshot snapshot) {
        if (snapshot == null || snapshot.areaVerdeId() == null) {
            return;
        }
        Long areaVerdeId = snapshot.areaVerdeId();
        ultimosSnapshots.put(areaVerdeId, snapshot);
        boolean republicar = false;
        for (ParteMetricas parte : ParteMetricas.values()) {
            if (!propiedad.esDueno(parte, areaVerdeId)) {
                continue;
            }
            AreaMetricas area = area(areaVerdeId);
            synchronized (area) {
                if (!area.inicializada(parte)) {
                    area.sembrar(parte, snapshot);
                } else if (!area.coincide(parte, snapshot)) {
                    republicar = true;
                }
            }
        }
        publicadorEventos.publishEvent(new MetricasActualizadasEvent(republicar ? areaVerdeId : null));
    }

    /** Tombstone en el tópico compactado: se olvida el snapshot del área. */
    public void olvidarSnapshot(Long areaVerdeId) {
        ultimosSnapshots.remove(areaVerdeId);
    }

    /**
     * Esta instancia recibió la partición de {@code parte} donde caen las áreas que cumplen
     * {@code enParticion}: siembra esa parte de cada área con su último snapshot (o la vacía si no hay).
     */
    public void asumirParte(ParteMetricas parte, Predicate<Long> enParticion) {
        for (Long areaVerdeId : areasConocidas()) {
            if (enParticion.test(areaVerdeId)) {
                area(areaVerdeId).sembrar(parte, ultimosSnapshots.get(areaVerdeId));
            }
        }
    }

    /** Áreas (con datos locales) cuya parte {@code parte} cae en la partición indicada por el predicado. */
    public List<Long> areasConParte(ParteMetricas parte, Predicate<Long> enParticion) {
        return areas.values().stream()
                .filter(area -> area.inicializada(parte))
                .map(area -> area.vista().areaVerdeId())
                .filter(enParticion)
                .sorted()
                .toList();
    }

    /** Esta instancia perdió la partición: descarta esa parte (el nuevo dueño la siembra del snapshot). */
    public void cederParte(ParteMetricas parte, Predicate<Long> enParticion) {
        areas.forEach((areaVerdeId, area) -> {
            if (enParticion.test(areaVerdeId)) {
                area.ceder(parte);
            }
        });
    }

    /**
     * Vista global de un área: cada parte sale del estado local si esta instancia es su dueña y tiene datos,
     * y si no, del último snapshot del tópico compactado.
     *
     * @param soloSiEsDueno true para publicar (exige ser dueño de alguna parte con datos)
     */
    private Optional<MetricasAreaSnapshot> vistaGlobal(Long areaVerdeId, boolean soloSiEsDueno) {
        AreaMetricas area = areas.get(areaVerdeId);
        AreaMetricas.Vista local = area == null ? null : area.vista();
        MetricasAreaSnapshot publicado = ultimosSnapshots.get(areaVerdeId);
        boolean reportesLocales = local != null && local.reportesInicializados()
                && propiedad.esDueno(ParteMetricas.REPORTES, areaVerdeId);
        boolean mantenimientosLocales = local != null && local.mantenimientosInicializados()
                && propiedad.esDueno(ParteMetricas.MANTENIMIENTOS, areaVerdeId);
        if (soloSiEsDueno ? !(reportesLocales || mantenimientosLocales) : (local == null || !local.tieneDatos()) && publicado == null) {
            return Optional.empty();
        }

        long reportesTotales = 0;
        Map<String, Long> porEstado = Map.of();
        Map<String, Long> porCategoria = Map.of();
        Double promedio = null;
        if (reportesLocales) {
            reportesTotales = local.reportesTotales();
            porEstado = local.reportesPorEstado();
            porCategoria = local.reportesPorCategoria();
            promedio = local.tiempoPromedioResolucionSegundos();
        } else if (publicado != null) {
            reportesTotales = publicado.reportesTotales();
            porEstado = publicado.reportesPorEstado() == null ? Map.of() : publicado.reportesPorEstado();
            porCategoria = publicado.reportesPorCategoria() == null ? Map.of() : publicado.reportesPorCategoria();
            promedio = publicado.tiempoPromedioResolucionSegundos();
        }
        long enCurso = 0;
        long completados = 0;
        if (mantenimientosLocales) {
            enCurso = local.mantenimientosEnCurso();
            completados = local.mantenimientosCompletados();
        } else if (publicado != null) {
            enCurso = publicado.mantenimientosEnCurso();
            completados = publicado.mantenimientosCompletados();
        }
        String nombre = local != null && local.areaNombre() != null ? local.areaNombre()
                : publicado == null ? null : publicado.areaNombre();
        Instant actualizado = masReciente(local == null ? null : local.actualizadoEn(),
                publicado == null ? null : publicado.actualizadoEn());
        return Optional.of(new MetricasAreaSnapshot(areaVerdeId, nombre, reportesTotales, porEstado, porCategoria,
                enCurso, completados, promedio, actualizado));
    }

    private static Instant masReciente(Instant a, Instant b) {
        if (a == null) {
            return b;
        }
        return b == null || a.isAfter(b) ? a : b;
    }

    private Set<Long> areasConocidas() {
        Set<Long> ids = new HashSet<>(areas.keySet());
        ids.addAll(ultimosSnapshots.keySet());
        return ids;
    }

    private interface Aplicacion {
        void aplicar(AreaMetricas area, Instant ahora);
    }

    private boolean procesar(String eventId, String tipo, Long areaVerdeId, String origen, Instant occurredAt,
                             String topico, Aplicacion aplicacion) {
        AreaMetricas area = area(areaVerdeId);
        Instant ahora = reloj.instant();
        // Comprobar, aplicar y recién entonces registrar el eventId, todo bajo el lock del área (un mismo
        // eventId siempre es de la misma área): una re-entrega concurrente espera al primer procesamiento y,
        // si este falló, no queda marcada como duplicada.
        synchronized (area) {
            if (procesados.contiene(eventId)) {
                duplicadosDescartados.increment();
                log.info("[METRICAS] Evento duplicado descartado (idempotencia) eventId={} tipo={}", eventId, tipo);
                return false;
            }
            aplicacion.aplicar(area, ahora);
            procesados.registrar(eventId);
        }
        totalProcesados.increment();
        ventana.registrar(ahora);
        eventosPorTipo.computeIfAbsent(tipo, t -> new LongAdder()).increment();
        ultimoEvento.set(new UltimoEvento(eventId, tipo, topico, areaVerdeId, origen, occurredAt, ahora));
        publicadorEventos.publishEvent(new MetricasActualizadasEvent(areaVerdeId));
        return true;
    }

    private AreaMetricas area(Long areaVerdeId) {
        return areas.computeIfAbsent(areaVerdeId, AreaMetricas::new);
    }

    private List<AreaMetricas.Vista> vistas() {
        return areas.values().stream()
                .map(AreaMetricas::vista)
                .filter(AreaMetricas.Vista::tieneDatos)
                .sorted(Comparator.comparing(AreaMetricas.Vista::areaVerdeId))
                .toList();
    }
}
