import { Injectable } from '@angular/core';
import {
  ActualizarConfigsRequest, ClusterInfo, ConfigsActualizadas, ConsumerGroupDetalle, ConsumerGroupResumen,
  CrearTopicoRequest, EstrategiaReset, MiembroGrupo, ParticionInfo, ParticionesActualizadas, ResultadoResetOffsets,
  TopicoCreado, TopicoDetalle, TopicoResumen
} from '../models/kafka.model';
import {
  EstadoSimulador, MensajeDlt, MetricasArea, MetricasResumen, ResultadoMensajeInvalido, UltimoEvento
} from '../models/metricas.model';

const TOPICO_REPORTES = 'areasverdes.reportes.eventos';
const TOPICO_MANT = 'areasverdes.mantenimientos.eventos';
const TOPICO_METRICAS = 'areasverdes.metricas.area';

const ESTADOS = ['PENDIENTE', 'EN_REVISION', 'EN_MANTENIMIENTO', 'RESUELTO'];
const CATEGORIAS = ['BASURA', 'PODA', 'ILUMINACION', 'JUEGOS_DANADOS', 'OTRO'];
/** Tópicos del contrato: como kafka-admin.protegidos, no se pueden eliminar. */
const PROTEGIDOS = new Set([
  TOPICO_REPORTES, TOPICO_MANT, TOPICO_METRICAS, TOPICO_REPORTES + '.DLT', TOPICO_MANT + '.DLT'
]);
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
  private eventosDlt = 0;
  private readonly porTipo: Record<string, number> = {};
  private ultimoEvento: UltimoEvento | null = null;
  private readonly ultimosDlt: MensajeDlt[] = [];
  /** timestamps (ms) de los eventos del último minuto, para eventos/min */
  private ventana: number[] = [];

  private simulador: EstadoSimulador = {
    activo: false, eventosPorSegundo: 0, duracionSegundos: 0, eventosEnviados: 0, iniciadoEn: null, finalizaEn: null,
    erroresDeEnvio: 0, maxEventosPorSegundo: 1000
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
    const delete7d = { 'cleanup.policy': 'delete', 'retention.ms': '604800000', 'min.insync.replicas': '2' };
    this.agregarTopico(TOPICO_REPORTES, 6, delete7d);
    this.agregarTopico(TOPICO_MANT, 3, { 'cleanup.policy': 'delete', 'retention.ms': '2592000000', 'min.insync.replicas': '2' });
    this.agregarTopico(TOPICO_METRICAS, 3, {
      'cleanup.policy': 'compact', 'min.cleanable.dirty.ratio': '0.1', 'segment.ms': '3600000', 'delete.retention.ms': '86400000'
    });
    this.agregarTopico(TOPICO_REPORTES + '.DLT', 6, { 'cleanup.policy': 'delete', 'retention.ms': '1209600000' });
    this.agregarTopico(TOPICO_MANT + '.DLT', 3, { 'cleanup.policy': 'delete', 'retention.ms': '1209600000' });
    this.topicos.set('__consumer_offsets', {
      nombre: '__consumer_offsets', particiones: 50, rf: 3, interno: true,
      fin: new Array(50).fill(0), inicio: new Array(50).fill(0), configs: { 'cleanup.policy': 'compact' }
    });

    this.agregarGrupo('metricas-tiempo-real', [TOPICO_REPORTES, TOPICO_MANT], 3);
    this.agregarGrupo('areas-reportes-sync', [TOPICO_REPORTES], 2);
    this.agregarGrupo('reportes-auditoria', [TOPICO_MANT], 2);
    this.agregarGrupo('metricas-dlt', [TOPICO_REPORTES + '.DLT', TOPICO_MANT + '.DLT'], 1);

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
      eventosUltimoMinuto: this.ventana.length,
      eventosPorTipo: { ...this.porTipo },
      reportesTotales: contar('reportesTotales'),
      reportesPorEstado: sumar('reportesPorEstado'),
      reportesPorCategoria: sumar('reportesPorCategoria'),
      reportesPorArea: Object.fromEntries(areas.map(a => [String(a.areaVerdeId), a.reportesTotales])),
      mantenimientosProgramados: contar('mantenimientosProgramados'),
      mantenimientosEnCurso: contar('mantenimientosEnCurso'),
      mantenimientosCompletados: contar('mantenimientosCompletados'),
      tiempoPromedioResolucionSegundos: resueltos ? Math.round(suma / resueltos) : null,
      mensajesEnDlt: this.eventosDlt,
      ultimosMensajesDlt: this.ultimosDlt.map(m => ({ ...m })),
      ultimoEvento: this.ultimoEvento ? { ...this.ultimoEvento } : null,
      generadoEn: new Date().toISOString()
    };
  }

  /** Misma forma que GET /api/metricas/areas (MetricasAreaResponse[]). */
  areasMetricas(): MetricasArea[] {
    this.avanzar();
    return [...this.areas.values()].map(a => ({
      ...a.snapshot,
      reportesPorEstado: { ...a.snapshot.reportesPorEstado },
      reportesPorCategoria: { ...a.snapshot.reportesPorCategoria }
    }));
  }

  estadoSimulador(): EstadoSimulador {
    this.avanzar();
    return { ...this.simulador };
  }

  iniciarSimulador(eventosPorSegundo: number, duracionSegundos: number): EstadoSimulador {
    this.avanzar();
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

  enviarInvalido(): ResultadoMensajeInvalido {
    this.avanzar();
    const t = this.topicos.get(TOPICO_REPORTES)!;
    const dlt = this.topicos.get(TOPICO_REPORTES + '.DLT')!;
    const particion = Math.floor(Math.random() * t.particiones);
    const offset = t.fin[particion]++;
    dlt.fin[particion]++;
    this.eventosDlt++;
    // El consumidor lo leyó (y confirmó) aunque terminó en la DLT.
    const g = this.grupos.get('metricas-tiempo-real')!;
    g.confirmados[TOPICO_REPORTES][particion] = t.fin[particion];
    const contenido = '{esto no es JSON';
    // El grupo metricas-dlt lo lee de la DLT y queda en "últimos mensajes DLT".
    this.ultimosDlt.unshift({
      topicoDlt: dlt.nombre, topicoOriginal: TOPICO_REPORTES, particionOriginal: particion, offsetOriginal: offset,
      key: null, excepcion: 'org.springframework.kafka.support.serializer.DeserializationException',
      causa: 'failed to deserialize', valor: contenido, recibidoEn: new Date().toISOString()
    });
    this.ultimosDlt.splice(20);
    return { tipo: 'json', topico: TOPICO_REPORTES, key: null, contenido, topicoDltEsperado: dlt.nombre };
  }

  /* ================= ms-kafka-admin ================= */

  cluster(): ClusterInfo {
    const brokers = [1, 2, 3].map(id => ({ id, host: 'kafka-' + id, port: 29092, rack: null }));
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
    if (this.topicos.has(req.nombre)) throw new Error('El tópico ya existe');
    const configs = { ...(req.configs ?? {}) };
    this.agregarTopico(req.nombre, req.particiones, configs, req.factorReplicacion);
    return { nombre: req.nombre, particiones: req.particiones, factorReplicacion: req.factorReplicacion, configs };
  }

  /** null en un valor = DELETE de la config (vuelve al valor por defecto), como el backend. */
  actualizarConfigs(nombre: string, cambios: ActualizarConfigsRequest): ConfigsActualizadas | null {
    const t = this.topicos.get(nombre);
    if (!t) return null;
    if (t.interno) throw new Error(`'${nombre}' es un tópico interno de Kafka: no se puede modificar su configuración`);
    const aplicadas: Record<string, string> = {};
    const restablecidas: string[] = [];
    for (const [clave, valor] of Object.entries(cambios)) {
      if (valor === null) { delete t.configs[clave]; restablecidas.push(clave); }
      else { t.configs[clave] = valor; aplicadas[clave] = valor; }
    }
    return { topico: nombre, aplicadas, restablecidas };
  }

  aumentarParticiones(nombre: string, total: number): ParticionesActualizadas | null {
    const t = this.topicos.get(nombre);
    if (!t) return null;
    if (total <= t.particiones) throw new Error('Solo se pueden aumentar las particiones');
    const anteriores = t.particiones;
    for (let i = t.particiones; i < total; i++) { t.fin.push(0); t.inicio.push(0); }
    t.particiones = total;
    for (const g of this.grupos.values()) {
      const c = g.confirmados[nombre];
      if (c) while (c.length < total) c.push(0);
    }
    return { nombre, particionesAnteriores: anteriores, particionesActuales: total };
  }

  eliminarTopico(nombre: string): boolean {
    if (PROTEGIDOS.has(nombre) || nombre.startsWith('__')) {
      throw new Error(`'${nombre}' es parte de la plataforma de streaming (kafka-admin.protegidos): no se puede eliminar`);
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

  resetOffsets(groupId: string, topico: string, estrategia: EstrategiaReset, valor?: string | null): ResultadoResetOffsets | null {
    const g = this.grupos.get(groupId);
    const t = this.topicos.get(topico);
    if (!g || !t) return null;
    const anteriores = g.confirmados[topico] ?? [];
    const nuevos = t.fin.map((fin, i) => {
      switch (estrategia) {
        case 'EARLIEST': return t.inicio[i];
        case 'LATEST': return fin;
        case 'OFFSET': return Math.min(fin, Math.max(t.inicio[i], Number(valor ?? 0)));
        default: return Math.max(t.inicio[i], fin - Math.floor(fin / 2));
      }
    });
    g.confirmados[topico] = nuevos;
    return {
      groupId, topico, estrategia,
      particiones: nuevos.map((offsetNuevo, particion) => ({ particion, offsetAnterior: anteriores[particion] ?? null, offsetNuevo }))
    };
  }

  eliminarGrupo(groupId: string): boolean {
    return this.grupos.delete(groupId);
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
