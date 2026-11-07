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

/** Valor publicado en areasverdes.metricas.area (key = areaVerdeId). */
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
 * → MetricasGlobalesResponse. El detalle por área NO viene aquí: está en GET /api/metricas/areas.
 */
export interface MetricasResumen {
  /** Eventos procesados (válidos) desde que arrancó el consumidor. */
  totalEventosProcesados: number;
  /** Reentregas descartadas por eventId repetido (idempotencia del consumidor). */
  eventosDuplicadosDescartados: number;
  /** Ventana deslizante del último minuto. */
  eventosUltimoMinuto: number;
  /** tipo de evento (REPORTE_CREADO, MANTENIMIENTO_INICIADO...) → cantidad. */
  eventosPorTipo: Record<string, number>;
  reportesTotales: number;
  reportesPorEstado: Record<string, number>;
  reportesPorCategoria: Record<string, number>;
  /** areaVerdeId (como string, clave JSON) → reportes. */
  reportesPorArea: Record<string, number>;
  mantenimientosProgramados: number;
  mantenimientosEnCurso: number;
  mantenimientosCompletados: number;
  tiempoPromedioResolucionSegundos: number | null;
  /** Mensajes leídos de los tópicos .DLT (inválidos o con error no recuperable). */
  mensajesEnDlt: number;
  ultimosMensajesDlt: MensajeDlt[];
  ultimoEvento: UltimoEvento | null;
  /** Instant ISO-8601. */
  generadoEn: string;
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
}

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
