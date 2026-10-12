/** Contratos de /api/admin/dlq y /api/admin/mensajeria (ms-reportes). */

export interface EstadoCola {
  nombre: string;
  tipo: 'trabajo' | 'dlq';
  mensajes: number;
  consumidores: number;
  existe: boolean;
}

export interface EstadoMensajeria {
  revisadoEn: string | null;
  brokerDisponible: boolean;
  colas: EstadoCola[];
  alertas: string[];
}

/** Una entrada del header x-death que RabbitMQ agrega al hacer dead-lettering. */
export interface RegistroMuerte {
  queue: string;
  reason: 'rejected' | 'expired' | 'maxlen' | string;
  count: number;
  time: string | null;
  exchange: string;
  routingKeys: string[];
}

export interface MensajeDlq {
  messageId: string | null;
  contentType: string | null;
  /** JSON parseado si se pudo; si no, texto. */
  body: unknown;
  exchangeOriginal: string | null;
  routingKeyOriginal: string | null;
  xDeath: RegistroMuerte[];
}

export interface ResultadoReproceso {
  reprocesados: number;
  omitidos: number;
}

export interface EstadoSimulacion {
  activo: boolean;
}

/* ---- Transactional Outbox (GET /api/admin/outbox en cada microservicio) ---- */

export type ServicioOutbox = 'ms-areas' | 'ms-reportes';
export type EstadoOutbox = 'PENDIENTE' | 'ENVIADO' | 'FALLIDO';

export interface OutboxEvento {
  id: number;
  exchange: string;
  routingKey: string;
  agregado: string;
  estado: EstadoOutbox;
  intentos: number;
  ultimoError: string | null;
  creadoEn: string;
  enviadoEn: string | null;
  proximoIntentoEn: string | null;
}

export interface OutboxResumen {
  servicio: ServicioOutbox;
  conteo: Record<EstadoOutbox, number>;
  pendientesAntiguos: number;
  pendientesYFallidos: OutboxEvento[];
  ultimos: OutboxEvento[];
  /** Los 5 ENVIADO más recientes por hora de envío. */
  ultimosEnviados: OutboxEvento[];
}
