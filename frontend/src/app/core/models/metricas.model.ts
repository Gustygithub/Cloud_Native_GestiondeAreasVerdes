/**
 * Contratos de ms-metricas (http://localhost:8084/api/metricas).
 *
 * ms-metricas consume los tópicos Kafka areasverdes.reportes.eventos y
 * areasverdes.mantenimientos.eventos (grupo metricas-tiempo-real), agrega en memoria
 * y publica el último snapshot por área en el tópico compactado areasverdes.metricas.area.
 * Los campos opcionales se toleran ausentes para no romper si el backend agrega o
 * quita información (mismo criterio que FAIL_ON_UNKNOWN_PROPERTIES=false en los consumidores).
 */

export type EstadoReporteKafka = 'PENDIENTE' | 'EN_REVISION' | 'EN_MANTENIMIENTO' | 'RESUELTO';
export type CategoriaReporteKafka = 'BASURA' | 'PODA' | 'ILUMINACION' | 'JUEGOS_DANADOS' | 'OTRO';

/**
 * MetricasAreaSnapshot: valor publicado en areasverdes.metricas.area (key = areaVerdeId) y elemento de
 * MetricasGlobalesResponse.areas. No trae mantenimientosProgramados ni eventosProcesados (sí MetricasAreaResponse).
 */
export interface MetricasAreaSnapshot {
  areaVerdeId: number;
  areaNombre: string | null;
  reportesTotales: number;
  reportesPorEstado: Record<string, number>;
  reportesPorCategoria: Record<string, number>;
  mantenimientosEnCurso: number;
  mantenimientosCompletados: number;
  tiempoPromedioResolucionSegundos: number | null;
  /** Instant ISO-8601. */
  actualizadoEn: string;
}

/** Elemento de GET /api/metricas/areas → MetricasAreaResponse (estado por área que se publica compactado). */
export interface MetricasArea {
  areaVerdeId: number;
  areaNombre: string | null;
  reportesTotales: number;
  reportesPorEstado: Record<string, number>;
  reportesPorCategoria: Record<string, number>;
  mantenimientosProgramados: number;
  mantenimientosEnCurso: number;
  mantenimientosCompletados: number;
  tiempoPromedioResolucionSegundos: number | null;
  eventosProcesados: number;
  /** Instant ISO-8601. */
  actualizadoEn: string;
}

/** MensajeDlt: mensaje leído de un tópico .DLT por el grupo metricas-dlt. */
export interface MensajeDlt {
  topicoDlt: string;
  topicoOriginal: string | null;
  particionOriginal: number | null;
  offsetOriginal: number | null;
  /**
   * Consumer group que rechazó el mensaje (header kafka_dlt-original-consumer-group); null si no vino.
   * Varios grupos leen el mismo tópico, así que un mensaje inválido deja una entrada por cada grupo.
   */
  grupoOriginal: string | null;
  key: string | null;
  excepcion: string | null;
  causa: string | null;
  valor: string | null;
  /** Instant ISO-8601. */
  recibidoEn: string;
}

/** UltimoEvento */
export interface UltimoEvento {
  eventId: string;
  tipo: string;
  topico: string;
  areaVerdeId: number | null;
  origen: string | null;
  occurredAt: string | null;
  procesadoEn: string;
}

/**
 * Agregado global: respuesta de GET /api/metricas y dato del evento SSE "metricas"
 * → MetricasGlobalesResponse. Incluye en `areas` la vista global por área (MetricasAreaSnapshot).
 * Con varias instancias, los contadores de eventos son de la instancia que responde; `areas` es global.
 */
export interface MetricasResumen {
  /** Eventos procesados (válidos) desde que arrancó el consumidor. */
  totalEventosProcesados: number;
  /** Reentregas descartadas por eventId repetido (idempotencia del consumidor). */
  eventosDuplicadosDescartados: number;
  /** Eventos procesados en la ventana deslizante de los últimos 60 s. */
  eventosPorMinuto: number;
  /** Eventos REPORTE_* procesados. */
  eventosReportes: number;
  /** Eventos MANTENIMIENTO_* procesados. */
  eventosMantenimientos: number;
  /** tipo de evento (REPORTE_CREADO, MANTENIMIENTO_INICIADO...) → cantidad. */
  eventosPorTipo: Record<string, number>;
  reportesTotales: number;
  reportesPorEstado: Record<string, number>;
  reportesPorCategoria: Record<string, number>;
  /** areaVerdeId (Map<Long, Long>: la clave JSON llega como string) → reportes. */
  reportesPorArea: Record<string, number>;
  mantenimientosProgramados: number;
  mantenimientosEnCurso: number;
  mantenimientosCompletados: number;
  tiempoPromedioResolucionSegundos: number | null;
  /** Mensajes de los tópicos .DLT que rechazó el grupo metricas-tiempo-real (no suma las copias de otros grupos). */
  eventosDlt: number;
  /** Mensajes leídos de los tópicos .DLT por grupo consumidor de origen (todos los grupos). */
  eventosDltPorGrupo: Record<string, number>;
  ultimosMensajesDlt: MensajeDlt[];
  ultimoEvento: UltimoEvento | null;
  /** Vista global por área (misma forma que los snapshots del tópico compactado). */
  areas: MetricasAreaSnapshot[];
  /** Instant ISO-8601. */
  actualizadoEn: string;
}

/** GET /api/metricas/simulador (y respuesta de iniciar/detener) → EstadoSimuladorResponse. */
export interface EstadoSimulador {
  activo: boolean;
  eventosPorSegundo: number;
  duracionSegundos: number;
  /** Instant ISO-8601 o null si nunca se inició. */
  iniciadoEn: string | null;
  finalizaEn: string | null;
  eventosEnviados: number;
  erroresDeEnvio: number;
  maxEventosPorSegundo: number;
}

/** Respuesta de POST /api/metricas/simulador/invalido → MensajeInvalidoResponse. */
export interface ResultadoMensajeInvalido {
  /** "json" (bytes que no son JSON) o "validacion" (JSON sin campos obligatorios). */
  tipo: string;
  topico: string;
  key: string | null;
  contenido: string;
  topicoDltEsperado: string;
  /** Explicación legible de lo que va a pasar con el mensaje. */
  mensaje: string;
}

/** Query param `tipo` de POST /api/metricas/simulador/invalido. */
export type TipoMensajeInvalido = 'json' | 'validacion';

/**
 * Cómo llega la información al panel:
 * - en-vivo: stream SSE abierto y entregando datos.
 * - polling: el SSE falló y se consulta GET /api/metricas cada 2 s mientras se reintenta.
 * - desconectado: ni el SSE ni el polling responden.
 */
export type ModoConexion = 'conectando' | 'en-vivo' | 'polling' | 'desconectado';

export interface ActualizacionMetricas {
  modo: ModoConexion;
  /** null cuando no hay datos nuevos (p. ej. al quedar desconectado). */
  resumen: MetricasResumen | null;
}
