package com.areasverdes.metricas.simulador;

import com.areasverdes.metricas.config.KafkaTopicos;
import com.areasverdes.metricas.dto.MantenimientoKafkaEvent;
import com.areasverdes.metricas.dto.ReporteKafkaEvent;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * Genera eventos sintéticos VÁLIDOS del contrato (origen = "simulador", áreas 9001 a 9005). Cada "caso"
 * recorre el ciclo completo de un reporte con su mantenimiento:
 * <pre>
 * REPORTE_CREADO (PENDIENTE) → EN_REVISION → MANTENIMIENTO_PROGRAMADO → EN_MANTENIMIENTO
 *   → MANTENIMIENTO_INICIADO → MANTENIMIENTO_COMPLETADO → RESUELTO
 * </pre>
 * Hay varios casos abiertos a la vez y se avanza uno al azar en cada evento, así el flujo se ve
 * continuo. Los ids parten de un número alto para no chocar con los reportes reales.
 * <p>
 * Ojo: el simulador escribe en los tópicos COMPARTIDOS, que también leen ms-areas (areas-reportes-sync) y
 * ms-reportes (reportes-auditoria). Por eso usa áreas que NO existen en ms-areas (ids 9001+ y nombres
 * "Área simulada N"): ms-areas las descarta como área inexistente y no altera las estadísticas de áreas
 * reales. ms-reportes sí deja los mantenimientos simulados en su auditoría (identificables por
 * origen = "simulador" y por el id de área).
 * No es thread-safe: lo usa un único hilo (el del simulador).
 */
class GeneradorEventosSimulados {

    static final String ORIGEN = "simulador";
    static final int AREAS = 5;
    /** Primer id de área simulada: fuera del rango de las áreas reales de ms-areas. */
    static final long PRIMERA_AREA = 9001;
    static final String[] CATEGORIAS = {"BASURA", "PODA", "ILUMINACION", "JUEGOS_DANADOS", "OTRO"};
    private static final int MIN_CASOS_ABIERTOS = 5;
    private static final int MAX_CASOS_ABIERTOS = 200;

    private static final class Caso {
        final long areaVerdeId;
        final long reporteId;
        final long mantenimientoId;
        final String categoria;
        int paso;

        Caso(long areaVerdeId, long reporteId, long mantenimientoId, String categoria) {
            this.areaVerdeId = areaVerdeId;
            this.reporteId = reporteId;
            this.mantenimientoId = mantenimientoId;
            this.categoria = categoria;
        }
    }

    private final Random azar;
    private final Clock reloj;
    private final List<Caso> abiertos = new ArrayList<>();
    private long siguienteId;

    GeneradorEventosSimulados(Random azar, Clock reloj, long idInicial) {
        this.azar = azar;
        this.reloj = reloj;
        this.siguienteId = idInicial;
    }

    EventoSimulado siguiente() {
        boolean abrirNuevo = abiertos.size() < MIN_CASOS_ABIERTOS
                || (abiertos.size() < MAX_CASOS_ABIERTOS && azar.nextDouble() < 0.3);
        if (abrirNuevo) {
            long area = PRIMERA_AREA + azar.nextInt(AREAS);
            long id = siguienteId++;
            Caso caso = new Caso(area, id, id, CATEGORIAS[azar.nextInt(CATEGORIAS.length)]);
            abiertos.add(caso);
            return avanzar(caso);
        }
        return avanzar(abiertos.get(azar.nextInt(abiertos.size())));
    }

    int casosAbiertos() {
        return abiertos.size();
    }

    private EventoSimulado avanzar(Caso caso) {
        int paso = caso.paso++;
        EventoSimulado evento = switch (paso) {
            case 0 -> reporte(caso, ReporteKafkaEvent.REPORTE_CREADO, null, "PENDIENTE");
            case 1 -> reporte(caso, ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, "PENDIENTE", "EN_REVISION");
            case 2 -> mantenimiento(caso, MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO);
            case 3 -> reporte(caso, ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, "EN_REVISION", "EN_MANTENIMIENTO");
            case 4 -> mantenimiento(caso, MantenimientoKafkaEvent.MANTENIMIENTO_INICIADO);
            case 5 -> mantenimiento(caso, MantenimientoKafkaEvent.MANTENIMIENTO_COMPLETADO);
            default -> reporte(caso, ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO, "EN_MANTENIMIENTO", "RESUELTO");
        };
        if (paso >= 6) {
            abiertos.remove(caso);
        }
        return evento;
    }

    private EventoSimulado reporte(Caso caso, String tipo, String estadoAnterior, String estadoNuevo) {
        ReporteKafkaEvent evento = new ReporteKafkaEvent(UUID.randomUUID().toString(), tipo, ahora(), 1, ORIGEN,
                caso.reporteId, caso.areaVerdeId, nombre(caso), caso.categoria, estadoAnterior, estadoNuevo);
        return new EventoSimulado(KafkaTopicos.REPORTES_EVENTOS, String.valueOf(caso.areaVerdeId), evento);
    }

    private EventoSimulado mantenimiento(Caso caso, String tipo) {
        LocalDate fecha = LocalDate.ofInstant(ahora(), ZoneId.of("America/Santiago")).plusDays(1 + azar.nextInt(7));
        MantenimientoKafkaEvent evento = new MantenimientoKafkaEvent(UUID.randomUUID().toString(), tipo, ahora(), 1,
                ORIGEN, caso.mantenimientoId, caso.areaVerdeId, nombre(caso), fecha,
                "Cuadrilla " + (1 + caso.areaVerdeId % 3), List.of(caso.reporteId));
        return new EventoSimulado(KafkaTopicos.MANTENIMIENTOS_EVENTOS, String.valueOf(caso.areaVerdeId), evento);
    }

    private static String nombre(Caso caso) {
        return "Área simulada " + (caso.areaVerdeId - PRIMERA_AREA + 1);
    }

    private Instant ahora() {
        return reloj.instant();
    }
}
