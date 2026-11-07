import { Injectable } from '@angular/core';
import {
  ActualizarConfigsRequest, ClusterInfo, ConfigsActualizadas, ConsumerGroupDetalle, ConsumerGroupResumen,
  CrearTopicoRequest, DiferenciaContrato, ErrorResponse, MiembroGrupo, ParticionInfo, ParticionesActualizadas,
  ResetOffsetsRequest, ResultadoResetOffsets, TopicoCreado, TopicoDetalle, TopicoResumen, VerificacionPlataforma
} from '../models/kafka.model';
import {
  EstadoSimulador, MensajeDlt, MetricasArea, MetricasAreaSnapshot, MetricasResumen, ResultadoMensajeInvalido,
  TipoMensajeInvalido, UltimoEvento
} from '../models/metricas.model';

/** Error de una operación demo con el status HTTP que respondería el backend. */
export class ErrorDemo extends Error {
  constructor(readonly status: number, mensaje: string) {
    super(mensaje);
  }
}

const RAZONES: Record<number, string> = {
  400: 'Bad Request', 404: 'Not Found', 409: 'Conflict', 503: 'Service Unavailable'
};

/** Error con la forma de HttpErrorResponse y cuerpo ErrorResponse, como el GlobalExceptionHandler. */
export function errorHttpDemo(status: number, message: string): { status: number; error: ErrorResponse } {
  return {
    status,
    error: { timestamp: new Date().toISOString(), status, error: RAZONES[status] ?? 'Error', message }
  };
}

const TOPICO_REPORTES = 'areasverdes.reportes.eventos';
const TOPICO_MANT = 'areasverdes.mantenimientos.eventos';
const TOPICO_METRICAS = 'areasverdes.metricas.area';

const ESTADOS = ['PENDIENTE', 'EN_REVISION', 'EN_MANTENIMIENTO', 'RESUELTO'];
const CATEGORIAS = ['BASURA', 'PODA', 'ILUMINACION', 'JUEGOS_DANADOS', 'OTRO'];
const SUFIJO_DLT = '.DLT';
const GRUPO_METRICAS = 'metricas-tiempo-real';
const MAX_EVENTOS_POR_SEGUNDO = 500;
const MAX_DURACION_SEGUNDOS = 3600;
const BROKERS = 3;
/** Tópicos del contrato: como kafka-admin.protegidos, no se pueden eliminar. */
const PROTEGIDOS = new Set([
  TOPICO_REPORTES, TOPICO_MANT, TOPICO_METRICAS, TOPICO_REPORTES + SUFIJO_DLT, TOPICO_MANT + SUFIJO_DLT
]);
/** Copia de kafka-admin.plataforma (application.yml de ms-kafka-admin con replicas=3 y min-isr=2). */
const PLATAFORMA: Record<string, { particiones: number; replicas: number; configs: Record<string, string> }> = {
  [TOPICO_REPORTES]: {
    particiones: 6, replicas: 3,
    configs: { 'cleanup.policy': 'delete', 'retention.ms': '604800000', 'min.insync.replicas': '2' }
  },
  [TOPICO_MANT]: {
    particiones: 3, replicas: 3,
    configs: { 'cleanup.policy': 'delete', 'retention.ms': '2592000000', 'min.insync.replicas': '2' }
  },
  [TOPICO_METRICAS]: {
    particiones: 3, replicas: 3,
    configs: {
      'cleanup.policy': 'compact', 'min.cleanable.dirty.ratio': '0.1', 'segment.ms': '3600000',
      'delete.retention.ms': '86400000', 'min.insync.replicas': '2'
    }
  },
  [TOPICO_REPORTES + SUFIJO_DLT]: {
    particiones: 6, replicas: 3,
    configs: { 'cleanup.policy': 'delete', 'retention.ms': '1209600000', 'min.insync.replicas': '2' }
  },
  [TOPICO_MANT + SUFIJO_DLT]: {
    particiones: 3, replicas: 3,
    configs: { 'cleanup.policy': 'delete', 'retention.ms': '1209600000', 'min.insync.replicas': '2' }
  }
};
/** Configs que el detalle muestra siempre (con su valor por defecto si no se fijaron). */
const CONFIGS_POR_DEFECTO: Record<string, string> = {
  'cleanup.policy': 'delete', 'retention.ms': '604800000', 'min.insync.replicas': '1', 'segment.ms': '604800000'
};
const AREAS: { id: number; nombre: string }[] = [
  { id: 1, nombre: 'Plaza Ñuñoa' },
  { id: 2, nombre: 'Parque Bustamante' },
  { id: 3, nombre: 'Jardín Japonés' },
  { id: 4, nombre: 'Plaza Brasil' }
];

interface TopicoDemo {
  nombre: string;
  particiones: number;
  rf: number;
  interno: boolean;
  /** offset final por partición (crece con los eventos simulados). */
  fin: number[];
  inicio: number[];
  configs: Record<string, string>;
}

interface GrupoDemo {
  groupId: string;
  topicos: string[];
  miembros: number;
  /** topico -> offset confirmado por partición */
  confirmados: Record<string, number[]>;
}

interface AreaDemo {
  snapshot: MetricasArea;
  sumaResolucion: number;
  resueltos: number;
}

/**
 * Simulación EN MEMORIA de Kafka + ms-metricas para el modo demo (environment.demo === true).
 *
 * No usa timers: cada lectura "avanza el reloj" según el tiempo real transcurrido y genera
 * los eventos que habrían llegado en ese lapso (base de ~2 ev/s + lo que pida el simulador).
 * Así los KPIs, los offsets de los tópicos y el lag de los consumer groups cambian en el
 * tiempo igual que con el backend real. Ver core/demo/demo-store.service.ts para el resto
 * de la app.
 */
@Injectable({ providedIn: 'root' })
export class DemoKafkaService {
  private ultimoAvance = Date.now();
  private resto = 0;
  private totalProcesados = 0;
  private eventosReportes = 0;
  private eventosMant = 0;
  /** Mensajes de DLT rechazados por el grupo metricas-tiempo-real (MetricasGlobalesResponse.eventosDlt). */
  private eventosDlt = 0;
  private readonly dltPorGrupo: Record<string, number> = {};
  private readonly porTipo: Record<string, number> = {};
  private ultimoEvento: UltimoEvento | null = null;
  private readonly ultimosDlt: MensajeDlt[] = [];
  /** timestamps (ms) de los eventos del último minuto, para eventos/min */
  private ventana: number[] = [];

  private simulador: EstadoSimulador = {
    activo: false, eventosPorSegundo: 0, duracionSegundos: 0, eventosEnviados: 0, iniciadoEn: null, finalizaEn: null,
    erroresDeEnvio: 0, maxEventosPorSegundo: MAX_EVENTOS_POR_SEGUNDO
  };

  private readonly areas = new Map<number, AreaDemo>();
  private readonly topicos = new Map<string, TopicoDemo>();
  private readonly grupos = new Map<string, GrupoDemo>();

  constructor() {
    for (const a of AREAS) {
      this.areas.set(a.id, {
        snapshot: {
          areaVerdeId: a.id, areaNombre: a.nombre, reportesTotales: 0,
          reportesPorEstado: Object.fromEntries(ESTADOS.map(e => [e, 0])),
          reportesPorCategoria: Object.fromEntries(CATEGORIAS.map(c => [c, 0])),
          mantenimientosProgramados: 0, mantenimientosEnCurso: 0, mantenimientosCompletados: 0,
          tiempoPromedioResolucionSegundos: null, eventosProcesados: 0, actualizadoEn: new Date().toISOString()
        },
        sumaResolucion: 0, resueltos: 0
      });
    }
    // Los tópicos de la plataforma arrancan cumpliendo el contrato (verificación OK).
    for (const [nombre, spec] of Object.entries(PLATAFORMA)) {
      this.agregarTopico(nombre, spec.particiones, spec.configs, spec.replicas);
    }
    this.topicos.set('__consumer_offsets', {
      nombre: '__consumer_offsets', particiones: 50, rf: 3, interno: true,
      fin: new Array(50).fill(0), inicio: new Array(50).fill(0), configs: { 'cleanup.policy': 'compact' }
    });

    this.agregarGrupo(GRUPO_METRICAS, [TOPICO_REPORTES, TOPICO_MANT], 3);
    this.agregarGrupo('areas-reportes-sync', [TOPICO_REPORTES], 2);
    this.agregarGrupo('reportes-auditoria', [TOPICO_MANT], 2);
    this.agregarGrupo('metricas-dlt', [TOPICO_REPORTES + SUFIJO_DLT, TOPICO_MANT + SUFIJO_DLT], 1);

    // Historial inicial para que la demo no arranque vacía.
    this.generar(120, Date.now() - 60_000);
  }

  /* ================= ms-metricas ================= */

  /** Misma forma que MetricasGlobalesResponse (GET /api/metricas y evento SSE "metricas"). */
  resumen(): MetricasResumen {
    this.avanzar();
    const areas = [...this.areas.values()].map(a => a.snapshot);
    const sumar = (campo: 'reportesPorEstado' | 'reportesPorCategoria') => {
      const total: Record<string, number> = {};
      for (const a of areas) for (const [k, v] of Object.entries(a[campo])) total[k] = (total[k] ?? 0) + v;
      return total;
    };
    const contar = (campo: 'reportesTotales' | 'mantenimientosProgramados' | 'mantenimientosEnCurso' | 'mantenimientosCompletados') =>
      areas.reduce((s, a) => s + a[campo], 0);
    let suma = 0; let resueltos = 0;
    for (const a of this.areas.values()) { suma += a.sumaResolucion; resueltos += a.resueltos; }
    return {
      totalEventosProcesados: this.totalProcesados,
      eventosDuplicadosDescartados: 0,
      eventosPorMinuto: this.ventana.length,
      eventosReportes: this.eventosReportes,
      eventosMantenimientos: this.eventosMant,
      eventosPorTipo: { ...this.porTipo },
      reportesTotales: contar('reportesTotales'),
      reportesPorEstado: sumar('reportesPorEstado'),
      reportesPorCategoria: sumar('reportesPorCategoria'),
      reportesPorArea: Object.fromEntries(areas.map(a => [String(a.areaVerdeId), a.reportesTotales])),
      mantenimientosProgramados: contar('mantenimientosProgramados'),
      mantenimientosEnCurso: contar('mantenimientosEnCurso'),
      mantenimientosCompletados: contar('mantenimientosCompletados'),
      tiempoPromedioResolucionSegundos: resueltos ? suma / resueltos : null,
      eventosDlt: this.eventosDlt,
      eventosDltPorGrupo: { ...this.dltPorGrupo },
      ultimosMensajesDlt: this.ultimosDlt.map(m => ({ ...m })),
      ultimoEvento: this.ultimoEvento ? { ...this.ultimoEvento } : null,
      areas: areas.filter(a => a.eventosProcesados > 0).map(a => this.snapshotDe(a)),
      actualizadoEn: new Date().toISOString()
    };
  }

  /** MetricasAreaSnapshot: sin mantenimientosProgramados ni eventosProcesados (como el tópico compactado). */
  private snapshotDe(a: MetricasArea): MetricasAreaSnapshot {
    return {
      areaVerdeId: a.areaVerdeId, areaNombre: a.areaNombre, reportesTotales: a.reportesTotales,
      reportesPorEstado: { ...a.reportesPorEstado }, reportesPorCategoria: { ...a.reportesPorCategoria },
      mantenimientosEnCurso: a.mantenimientosEnCurso, mantenimientosCompletados: a.mantenimientosCompletados,
      tiempoPromedioResolucionSegundos: a.tiempoPromedioResolucionSegundos, actualizadoEn: a.actualizadoEn
    };
  }

  /** Misma forma que GET /api/metricas/areas (MetricasAreaResponse[]). */
  areasMetricas(): MetricasArea[] {
    this.avanzar();
    return [...this.areas.values()].filter(a => a.snapshot.eventosProcesados > 0).map(a => ({
      ...a.snapshot,
      reportesPorEstado: { ...a.snapshot.reportesPorEstado },
      reportesPorCategoria: { ...a.snapshot.reportesPorCategoria }
    }));
  }

  estadoSimulador(): EstadoSimulador {
    this.avanzar();
    return { ...this.simulador };
  }

  /** Mismas validaciones que SimuladorEventosService.iniciar (400 fuera de rango, 409 si ya corre). */
  iniciarSimulador(eventosPorSegundo: number, duracionSegundos: number): EstadoSimulador {
    this.avanzar();
    if (eventosPorSegundo < 1 || eventosPorSegundo > MAX_EVENTOS_POR_SEGUNDO) {
      throw new ErrorDemo(400, `eventosPorSegundo: debe estar entre 1 y ${MAX_EVENTOS_POR_SEGUNDO}`);
    }
    if (duracionSegundos < 1 || duracionSegundos > MAX_DURACION_SEGUNDOS) {
      throw new ErrorDemo(400, `duracionSegundos: debe estar entre 1 y ${MAX_DURACION_SEGUNDOS}`);
    }
    if (this.simulador.activo) {
      throw new ErrorDemo(409, 'El simulador ya está corriendo; deténgalo antes de iniciar otra corrida');
    }
    const ahora = Date.now();
    this.simulador = {
      ...this.simulador, activo: true, eventosPorSegundo, duracionSegundos, eventosEnviados: 0, erroresDeEnvio: 0,
      iniciadoEn: new Date(ahora).toISOString(), finalizaEn: new Date(ahora + duracionSegundos * 1000).toISOString()
    };
    return { ...this.simulador };
  }

  detenerSimulador(): EstadoSimulador {
    this.avanzar();
    this.simulador = { ...this.simulador, activo: false };
    return { ...this.simulador };
  }

  /**
   * Como SimuladorEventosService.publicarInvalido: el mensaje va a areasverdes.reportes.eventos (key = área 1)
   * y CADA grupo que lee ese tópico (metricas-tiempo-real y areas-reportes-sync) lo rechaza y deja su copia en la DLT.
   */
  enviarInvalido(tipo: TipoMensajeInvalido = 'json'): ResultadoMensajeInvalido {
    this.avanzar();
    if (tipo !== 'json' && tipo !== 'validacion') {
      throw new ErrorDemo(400, `tipo: valor no permitido '${tipo}' (valores válidos: json, validacion)`);
    }
    const t = this.topicos.get(TOPICO_REPORTES);
    const dlt = this.topicos.get(TOPICO_REPORTES + SUFIJO_DLT);
    if (!t || !dlt) throw new ErrorDemo(503, `El tópico '${TOPICO_REPORTES}' no existe en el clúster demo`);
    const key = String(AREAS[0].id);
    const particion = AREAS[0].id % t.particiones;
    const offset = t.fin[particion]++;
    const contenido = tipo === 'json'
      ? '{"eventId": "roto", "tipo": REPORTE_CREADO, esto no es JSON'
      : '{eventId=, tipo=REPORTE_INVENTADO, origen=simulador, areaVerdeId=1}';
    const excepcion = tipo === 'json'
      ? 'org.springframework.kafka.support.serializer.DeserializationException'
      : 'com.areasverdes.metricas.exception.EventoInvalidoException';
    const causa = tipo === 'json' ? 'failed to deserialize' : 'eventId: no debe estar vacío, tipo: debe ser REPORTE_CREADO o REPORTE_ESTADO_CAMBIADO';
    const grupos = [...this.grupos.values()].filter(g => g.confirmados[TOPICO_REPORTES] && g.miembros > 0);
    for (const g of grupos) {
      // El grupo lo leyó (y confirmó) aunque terminó en la DLT: una copia por grupo.
      g.confirmados[TOPICO_REPORTES][particion] = t.fin[particion];
      dlt.fin[particion % dlt.particiones]++;
      this.dltPorGrupo[g.groupId] = (this.dltPorGrupo[g.groupId] ?? 0) + 1;
      if (g.groupId === GRUPO_METRICAS) this.eventosDlt++;
      this.ultimosDlt.unshift({
        topicoDlt: dlt.nombre, topicoOriginal: TOPICO_REPORTES, particionOriginal: particion, offsetOriginal: offset,
        grupoOriginal: g.groupId, key, excepcion, causa, valor: contenido, recibidoEn: new Date().toISOString()
      });
    }
    this.ultimosDlt.splice(20);
    const mensaje = tipo === 'json'
      ? `Mensaje con JSON mal formado publicado: falla la deserialización y va directo a ${dlt.nombre}`
      : `Evento sin campos obligatorios publicado: falla la validación y va directo a ${dlt.nombre}`;
    return { tipo, topico: TOPICO_REPORTES, key, contenido, topicoDltEsperado: dlt.nombre, mensaje };
  }

  /* ================= ms-kafka-admin ================= */

  cluster(): ClusterInfo {
    const brokers = Array.from({ length: BROKERS }, (_, i) => ({ id: i + 1, host: 'kafka-' + (i + 1), port: 29092, rack: null }));
    return { clusterId: 'demo-areasverdes-cluster', controller: { ...brokers[0] }, cantidadBrokers: brokers.length, brokers };
  }

  listarTopicos(): TopicoResumen[] {
    this.avanzar();
    return [...this.topicos.values()]
      .map(t => ({
        nombre: t.nombre, particiones: t.particiones, factorReplicacion: t.rf, interno: t.interno,
        protegido: t.interno || PROTEGIDOS.has(t.nombre)
      }))
      .sort((a, b) => a.nombre.localeCompare(b.nombre));
  }

  detalleTopico(nombre: string): TopicoDetalle | null {
    this.avanzar();
    const t = this.topicos.get(nombre);
    if (!t) return null;
    const detalleParticiones: ParticionInfo[] = t.fin.map((fin, i) => {
      const replicas = [0, 1, 2].slice(0, t.rf).map(k => ((i + k) % 3) + 1);
      return {
        particion: i, lider: replicas[0], replicas, isr: [...replicas], offsetInicio: t.inicio[i], offsetFin: fin,
        mensajes: Math.max(0, fin - t.inicio[i])
      };
    });
    const claves = new Set([...Object.keys(CONFIGS_POR_DEFECTO), ...Object.keys(t.configs)]);
    const configs = [...claves].sort().map(clave => {
      const propia = t.configs[clave];
      return {
        nombre: clave, valor: propia ?? CONFIGS_POR_DEFECTO[clave] ?? null,
        origen: propia !== undefined ? 'DYNAMIC_TOPIC_CONFIG' : 'DEFAULT_CONFIG',
        porDefecto: propia === undefined, sensible: false
      };
    });
    return {
      nombre: t.nombre, topicId: 'demo-' + t.nombre, interno: t.interno, protegido: t.interno || PROTEGIDOS.has(t.nombre),
      particiones: t.particiones, factorReplicacion: t.rf,
      mensajesTotales: detalleParticiones.reduce((s, p) => s + p.mensajes, 0),
      detalleParticiones, configs
    };
  }

  crearTopico(req: CrearTopicoRequest): TopicoCreado {
    this.rechazarSiInterno(req.nombre, 'crear');
    if (req.factorReplicacion > BROKERS) {
      throw new ErrorDemo(400, `factorReplicacion: ${req.factorReplicacion} supera la cantidad de brokers del clúster (${BROKERS})`);
    }
    if (this.topicos.has(req.nombre)) throw new ErrorDemo(409, `El tópico '${req.nombre}' ya existe`);
    const configs = { ...(req.configs ?? {}) };
    this.agregarTopico(req.nombre, req.particiones, configs, req.factorReplicacion);
    return { nombre: req.nombre, particiones: req.particiones, factorReplicacion: req.factorReplicacion, configs };
  }

  /** null en un valor = DELETE de la config (vuelve al valor por defecto), como el backend. */
  actualizarConfigs(nombre: string, cambios: ActualizarConfigsRequest): ConfigsActualizadas | null {
    const t = this.topicos.get(nombre);
    if (!t) return null;
    this.rechazarSiInterno(nombre, 'modificar la configuración de');
    if (Object.keys(cambios).length === 0) {
      throw new ErrorDemo(400, 'Debe indicar al menos una configuración (clave → valor, o null para restablecer)');
    }
    if (PROTEGIDOS.has(nombre)) this.protegerContrato(nombre, cambios);
    const aplicadas: Record<string, string> = {};
    const restablecidas: string[] = [];
    for (const [clave, valor] of Object.entries(cambios)) {
      if (valor === null) { delete t.configs[clave]; restablecidas.push(clave); }
      else { t.configs[clave] = valor; aplicadas[clave] = valor; }
    }
    return { topico: nombre, aplicadas, restablecidas };
  }

  /** Como KafkaAdminService.ampliarParticiones: protege la plataforma y amplía también la DLT hermana. */
  aumentarParticiones(nombre: string, total: number): ParticionesActualizadas | null {
    this.rechazarSiInterno(nombre, 'cambiar las particiones de');
    const nombreDlt = nombre + SUFIJO_DLT;
    if (PROTEGIDOS.has(nombre) || PROTEGIDOS.has(nombreDlt)) {
      throw new ErrorDemo(409, `'${nombre}' es parte de la plataforma de streaming (kafka-admin.protegidos): no se pueden ` +
        'cambiar sus particiones por esta API. La key (areaVerdeId) fija la partición y el orden por área, y su DLT debe ' +
        'conservar las mismas particiones que el origen; el cambio se hace en el contrato de tópicos y se despliega en todos los servicios');
    }
    const t = this.topicos.get(nombre);
    if (!t) return null;
    const anteriores = t.particiones;
    if (total <= anteriores) {
      throw new ErrorDemo(400, `total: debe ser mayor que las particiones actuales (${anteriores}); Kafka no permite reducir particiones`);
    }
    this.ampliar(t, total);
    let dltAmpliada: string | null = null;
    const dlt = nombre.endsWith(SUFIJO_DLT) ? undefined : this.topicos.get(nombreDlt);
    if (dlt && dlt.particiones < total) {
      this.ampliar(dlt, total);
      dltAmpliada = dlt.nombre;
    }
    return { nombre, particionesAnteriores: anteriores, particionesActuales: total, dltAmpliada };
  }

  private ampliar(t: TopicoDemo, total: number): void {
    for (let i = t.particiones; i < total; i++) { t.fin.push(0); t.inicio.push(0); }
    t.particiones = total;
    for (const g of this.grupos.values()) {
      const c = g.confirmados[t.nombre];
      if (c) while (c.length < total) c.push(0);
    }
  }

  /** GET /topics/plataforma/verificacion: mismas comprobaciones que KafkaAdminService.verificarPlataforma. */
  verificarPlataforma(): VerificacionPlataforma {
    const topicos = Object.entries(PLATAFORMA).map(([nombre, spec]) => {
      const t = this.topicos.get(nombre);
      if (!t) {
        return { nombre, existe: false, cumple: false, diferencias: [{ propiedad: 'existe', esperado: 'sí', actual: 'no' }] };
      }
      const diferencias: DiferenciaContrato[] = [];
      if (spec.particiones !== t.particiones) {
        diferencias.push({ propiedad: 'particiones', esperado: String(spec.particiones), actual: String(t.particiones) });
      }
      if (spec.replicas !== t.rf) {
        diferencias.push({ propiedad: 'factorReplicacion', esperado: String(spec.replicas), actual: String(t.rf) });
      }
      for (const [clave, esperado] of Object.entries(spec.configs)) {
        const actual = t.configs[clave] ?? CONFIGS_POR_DEFECTO[clave] ?? null;
        if (actual !== esperado) diferencias.push({ propiedad: clave, esperado, actual });
      }
      if (nombre.endsWith(SUFIJO_DLT)) {
        const origen = this.topicos.get(nombre.slice(0, -SUFIJO_DLT.length));
        if (origen && origen.particiones !== t.particiones) {
          diferencias.push({
            propiedad: `particiones (iguales al origen '${origen.nombre}')`,
            esperado: String(origen.particiones), actual: String(t.particiones)
          });
        }
      }
      return { nombre, existe: true, cumple: diferencias.length === 0, diferencias };
    });
    return { cumple: topicos.every(t => t.cumple), topicos };
  }

  eliminarTopico(nombre: string): boolean {
    this.rechazarSiInterno(nombre, 'eliminar');
    if (PROTEGIDOS.has(nombre)) {
      throw new ErrorDemo(409, `'${nombre}' es parte de la plataforma de streaming (kafka-admin.protegidos): no se puede eliminar`);
    }
    for (const g of this.grupos.values()) delete g.confirmados[nombre];
    return this.topicos.delete(nombre);
  }

  listarGrupos(): ConsumerGroupResumen[] {
    this.avanzar();
    return [...this.grupos.values()].map(g => {
      const d = this.detalleGrupo(g.groupId)!;
      return { groupId: g.groupId, estado: d.estado, miembros: g.miembros, lagTotal: d.lagTotal };
    });
  }

  detalleGrupo(groupId: string): ConsumerGroupDetalle | null {
    this.avanzar();
    const g = this.grupos.get(groupId);
    if (!g) return null;
    const offsets = Object.entries(g.confirmados).flatMap(([topico, conf]) => {
      const t = this.topicos.get(topico);
      if (!t) return [];
      return conf.map((c, particion) => ({
        topico, particion, offsetComprometido: c, logEndOffset: t.fin[particion],
        lag: Math.max(0, t.fin[particion] - c)
      }));
    });
    // Reparto round-robin de las particiones entre los miembros del grupo.
    const miembros: MiembroGrupo[] = Array.from({ length: g.miembros }, (_, i) => ({
      memberId: `${groupId}-${i + 1}-demo`, clientId: `${groupId}-${i + 1}`, host: '/172.18.0.' + (10 + i),
      asignaciones: offsets.filter(o => o.particion % g.miembros === i).map(o => ({ topico: o.topico, particion: o.particion }))
    }));
    return {
      groupId, estado: g.miembros > 0 ? 'STABLE' : 'EMPTY', coordinador: '1@kafka-1:29092',
      estrategiaAsignacion: g.miembros > 0 ? 'cooperative-sticky' : null, miembros, offsets,
      lagTotal: offsets.reduce((s, o) => s + o.lag, 0)
    };
  }

  /**
   * Como KafkaAdminService.resetearOffsets: exige el grupo vacío (409) y un groupId existente (404) salvo
   * crearSiNoExiste = true, que crea el grupo al comprometer los offsets.
   */
  resetOffsets(groupId: string, req: ResetOffsetsRequest): ResultadoResetOffsets | null {
    const { topico, estrategia, valor } = req;
    this.rechazarSiInterno(topico, 'reposicionar offsets en');
    let g = this.grupos.get(groupId);
    if (!g) {
      if (req.crearSiNoExiste !== true) {
        throw new ErrorDemo(404, `El consumer group '${groupId}' no existe (para posicionar un grupo nuevo envíe "crearSiNoExiste": true)`);
      }
      g = { groupId, topicos: [], miembros: 0, confirmados: {} };
      this.grupos.set(groupId, g);
    }
    this.exigirGrupoVacio(g, 'reposicionar sus offsets');
    const t = this.topicos.get(topico);
    if (!t) throw new ErrorDemo(404, `El tópico '${topico}' no existe`);
    let numero = 0;
    if (estrategia === 'OFFSET' || estrategia === 'TIMESTAMP') {
      if (valor === null || valor === undefined || String(valor).trim() === '') {
        throw new ErrorDemo(400, estrategia === 'OFFSET'
          ? 'valor: es obligatorio con la estrategia OFFSET (número >= 0)'
          : 'valor: es obligatorio con la estrategia TIMESTAMP (epoch en milisegundos o fecha ISO-8601)');
      }
      numero = /^\d+$/.test(String(valor)) ? Number(valor) : Date.parse(String(valor));
      if (Number.isNaN(numero) || numero < 0) throw new ErrorDemo(400, `valor: '${valor}' no es válido para ${estrategia}`);
    }
    const anteriores = g.confirmados[topico] ?? [];
    const nuevos = t.fin.map((fin, i) => {
      switch (estrategia) {
        case 'EARLIEST': return t.inicio[i];
        case 'LATEST': return fin;
        case 'OFFSET': return Math.min(fin, Math.max(t.inicio[i], numero));
        default: return Math.max(t.inicio[i], fin - Math.floor(fin / 2));
      }
    });
    g.confirmados[topico] = nuevos;
    if (!g.topicos.includes(topico)) g.topicos.push(topico);
    return {
      groupId, topico, estrategia,
      particiones: nuevos.map((offsetNuevo, particion) => ({ particion, offsetAnterior: anteriores[particion] ?? null, offsetNuevo }))
    };
  }

  eliminarGrupo(groupId: string): boolean {
    const g = this.grupos.get(groupId);
    if (!g) return false;
    this.exigirGrupoVacio(g, 'eliminarlo');
    return this.grupos.delete(groupId);
  }

  /** Detiene (demo) los consumidores de un grupo para poder resetear/eliminar sus offsets. */
  detenerConsumidores(groupId: string): void {
    const g = this.grupos.get(groupId);
    if (g) g.miembros = 0;
  }

  /* ================= reglas (mismos mensajes que ms-kafka-admin) ================= */

  private rechazarSiInterno(nombre: string, accion: string): void {
    if (nombre.startsWith('__') || this.topicos.get(nombre)?.interno) {
      throw new ErrorDemo(409, `'${nombre}' es un tópico interno de Kafka: no se puede ${accion} por esta API`);
    }
  }

  private protegerContrato(nombre: string, cambios: ActualizarConfigsRequest): void {
    if ('cleanup.policy' in cambios) {
      throw new ErrorDemo(409, `'${nombre}' es parte de la plataforma de streaming: su cleanup.policy la fija el contrato ` +
        '(delete en eventos y DLT, compact en el snapshot por área) y no se puede cambiar por esta API');
    }
    const minimo = Number(PLATAFORMA[nombre]?.configs['min.insync.replicas'] ?? 0);
    if (minimo && 'min.insync.replicas' in cambios) {
      const nuevo = cambios['min.insync.replicas'];
      if (nuevo === null || Number(nuevo) < minimo) {
        throw new ErrorDemo(409, `'${nombre}' es parte de la plataforma de streaming: min.insync.replicas no puede quedar ` +
          `por debajo de ${minimo} (contrato) ` + (nuevo === null ? 'ni volver al valor por defecto del broker' : `(se pidió ${nuevo})`));
      }
    }
  }

  private exigirGrupoVacio(g: GrupoDemo, accion: string): void {
    if (g.miembros > 0) {
      throw new ErrorDemo(409, `El consumer group '${g.groupId}' está STABLE con ${g.miembros} miembro(s) activo(s): ` +
        `detenga sus consumidores antes de ${accion}`);
    }
  }

  /* ================= simulación ================= */

  private agregarTopico(nombre: string, particiones: number, configs: Record<string, string>, rf = 3): void {
    this.topicos.set(nombre, {
      nombre, particiones, rf, interno: false,
      fin: new Array(particiones).fill(0), inicio: new Array(particiones).fill(0), configs: { ...configs }
    });
  }

  private agregarGrupo(groupId: string, topicos: string[], miembros: number): void {
    const confirmados: Record<string, number[]> = {};
    for (const t of topicos) confirmados[t] = new Array(this.topicos.get(t)!.particiones).fill(0);
    this.grupos.set(groupId, { groupId, topicos, miembros, confirmados });
  }

  /** Genera los eventos correspondientes al tiempo transcurrido desde la última lectura. */
  private avanzar(): void {
    const ahora = Date.now();
    const seg = Math.min(30, (ahora - this.ultimoAvance) / 1000);
    this.ultimoAvance = ahora;
    if (seg <= 0) return;

    let tasa = 2;
    if (this.simulador.activo) {
      const fin = this.simulador.finalizaEn ? Date.parse(this.simulador.finalizaEn) : ahora;
      if (ahora >= fin) {
        this.simulador = { ...this.simulador, activo: false };
      } else {
        tasa += this.simulador.eventosPorSegundo;
      }
    }
    const exacto = tasa * seg * (0.7 + Math.random() * 0.6) + this.resto;
    const n = Math.floor(exacto);
    this.resto = exacto - n;
    if (this.simulador.activo) {
      this.simulador.eventosEnviados += Math.max(0, n - Math.round(2 * seg));
    }
    this.generar(n, ahora - seg * 1000);
    this.ventana = this.ventana.filter(t => t > ahora - 60_000);
  }

  private generar(n: number, desde: number): void {
    const ahora = Date.now();
    for (let i = 0; i < n; i++) {
      const ts = desde + ((ahora - desde) * (i + 1)) / Math.max(1, n);
      const area = this.areas.get(AREAS[Math.floor(Math.random() * AREAS.length)].id)!;
      const s = area.snapshot;
      const esReporte = Math.random() < 0.8;
      const topico = this.topicos.get(esReporte ? TOPICO_REPORTES : TOPICO_MANT);
      if (topico) {
        // key = areaVerdeId => misma partición para la misma área (orden por área).
        topico.fin[s.areaVerdeId % topico.particiones]++;
      }
      let tipo: string;
      if (esReporte) {
        this.eventosReportes++;
        tipo = 'REPORTE_ESTADO_CAMBIADO';
        if (Math.random() < 0.55 || s.reportesPorEstado['PENDIENTE'] === 0) {
          tipo = 'REPORTE_CREADO';
          s.reportesTotales++;
          s.reportesPorEstado['PENDIENTE']++;
          const cat = CATEGORIAS[Math.floor(Math.random() * CATEGORIAS.length)];
          s.reportesPorCategoria[cat]++;
        } else {
          // Cambio de estado: avanza uno que no esté resuelto.
          const idx = Math.floor(Math.random() * 3);
          const desdeEstado = ESTADOS[idx];
          if (s.reportesPorEstado[desdeEstado] > 0) {
            s.reportesPorEstado[desdeEstado]--;
            s.reportesPorEstado[ESTADOS[idx + 1]]++;
            if (ESTADOS[idx + 1] === 'RESUELTO') {
              area.resueltos++;
              area.sumaResolucion += 3600 + Math.random() * 86400;
              s.tiempoPromedioResolucionSegundos = Math.round(area.sumaResolucion / area.resueltos);
            }
          }
        }
      } else {
        this.eventosMant++;
        if (s.mantenimientosEnCurso > 0 && Math.random() < 0.5) {
          tipo = 'MANTENIMIENTO_COMPLETADO';
          s.mantenimientosEnCurso--;
          s.mantenimientosCompletados++;
        } else if (s.mantenimientosProgramados > 0 && Math.random() < 0.6) {
          tipo = 'MANTENIMIENTO_INICIADO';
          s.mantenimientosProgramados--;
          s.mantenimientosEnCurso++;
        } else {
          tipo = 'MANTENIMIENTO_PROGRAMADO';
          s.mantenimientosProgramados++;
        }
      }
      this.porTipo[tipo] = (this.porTipo[tipo] ?? 0) + 1;
      const isoTs = new Date(ts).toISOString();
      this.ultimoEvento = {
        eventId: 'demo-' + (this.totalProcesados + 1), tipo, topico: esReporte ? TOPICO_REPORTES : TOPICO_MANT,
        areaVerdeId: s.areaVerdeId, origen: 'simulador', occurredAt: isoTs, procesadoEn: isoTs
      };
      s.eventosProcesados++;
      s.actualizadoEn = isoTs;
      this.totalProcesados++;
      this.ventana.push(ts);
    }
    // Cada área publica su snapshot en el tópico compactado.
    const met = this.topicos.get(TOPICO_METRICAS);
    if (met && n > 0) for (const a of AREAS) met.fin[a.id % met.particiones]++;
    this.avanzarConsumidores();
  }

  /** Los grupos activos consumen casi todo; queda un pequeño lag variable. */
  private avanzarConsumidores(): void {
    for (const g of this.grupos.values()) {
      for (const [topico, conf] of Object.entries(g.confirmados)) {
        const t = this.topicos.get(topico);
        if (!t || g.miembros === 0) continue;
        for (let p = 0; p < conf.length; p++) {
          const pendiente = t.fin[p] - conf[p];
          if (pendiente > 0) conf[p] += Math.max(0, pendiente - Math.floor(Math.random() * 4));
        }
      }
    }
  }
}
