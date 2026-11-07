/**
 * Contratos de ms-kafka-admin (http://localhost:8085/api/kafka). Solo rol Admin.
 * Envuelve el AdminClient de Kafka: clúster, tópicos y consumer groups.
 *
 * Cada interfaz replica un record de ms-kafka-admin/.../dto (el nombre Java se indica
 * en el comentario). Si el backend cambia un DTO, hay que cambiarlo aquí también.
 */

/** BrokerResponse */
export interface BrokerInfo {
  id: number;
  host: string;
  port: number;
  rack: string | null;
}

/** GET /cluster → ClusterResponse */
export interface ClusterInfo {
  clusterId: string | null;
  /** Broker controlador; null si el clúster no lo informa. */
  controller: BrokerInfo | null;
  cantidadBrokers: number;
  brokers: BrokerInfo[];
}

/** Elemento de GET /topics → TopicResumenResponse */
export interface TopicoResumen {
  nombre: string;
  particiones: number;
  factorReplicacion: number;
  interno: boolean;
  /** Tópico del contrato de la plataforma (kafka-admin.protegidos): no se puede eliminar. */
  protegido: boolean;
}

/** ParticionResponse */
export interface ParticionInfo {
  particion: number;
  /** id del broker líder; null si la partición está sin líder (offline). */
  lider: number | null;
  replicas: number[];
  isr: number[];
  offsetInicio: number;
  offsetFin: number;
  /** Mensajes retenidos (offsetFin - offsetInicio). */
  mensajes: number;
}

/** ConfigResponse */
export interface ConfigTopico {
  nombre: string;
  /** null si el valor es sensible o no está definido. */
  valor: string | null;
  /** Origen de Kafka: DYNAMIC_TOPIC_CONFIG, DEFAULT_CONFIG, STATIC_BROKER_CONFIG... */
  origen: string;
  porDefecto: boolean;
  sensible: boolean;
}

/** GET /topics/{nombre} → TopicDetalleResponse */
export interface TopicoDetalle {
  nombre: string;
  topicId: string | null;
  interno: boolean;
  protegido: boolean;
  /** Cantidad de particiones. */
  particiones: number;
  factorReplicacion: number;
  mensajesTotales: number;
  detalleParticiones: ParticionInfo[];
  /** Configuración efectiva del tópico (retention.ms, cleanup.policy, min.insync.replicas...). */
  configs: ConfigTopico[];
}

/** POST /topics → TopicRequest */
export interface CrearTopicoRequest {
  nombre: string;
  particiones: number;
  factorReplicacion: number;
  configs?: Record<string, string>;
}

/** Respuesta de POST /topics → TopicCreadoResponse */
export interface TopicoCreado {
  nombre: string;
  particiones: number;
  factorReplicacion: number;
  configs: Record<string, string>;
}

/**
 * PATCH /topics/{nombre}/configs: mapa PLANO clave → valor (no va envuelto).
 * Un valor null restablece la config a su valor por defecto.
 */
export type ActualizarConfigsRequest = Record<string, string | null>;

/** Respuesta del PATCH → ConfigsActualizadasResponse */
export interface ConfigsActualizadas {
  topico: string;
  aplicadas: Record<string, string>;
  restablecidas: string[];
}

/** POST /topics/{nombre}/particiones → ParticionesRequest (total = cantidad final). */
export interface AumentarParticionesRequest {
  total: number;
}

/** Respuesta → ParticionesResponse */
export interface ParticionesActualizadas {
  nombre: string;
  particionesAnteriores: number;
  particionesActuales: number;
}

export type EstadoConsumerGroup =
  | 'STABLE' | 'PREPARING_REBALANCE' | 'COMPLETING_REBALANCE' | 'EMPTY' | 'DEAD' | 'UNKNOWN' | string;

/** Elemento de GET /consumer-groups → ConsumerGroupResumenResponse */
export interface ConsumerGroupResumen {
  groupId: string;
  estado: EstadoConsumerGroup;
  miembros: number;
  lagTotal: number;
}

/** AsignacionResponse */
export interface AsignacionParticion {
  topico: string;
  particion: number;
}

/** MiembroResponse */
export interface MiembroGrupo {
  memberId: string;
  clientId: string;
  host: string;
  /** Particiones asignadas a este miembro. */
  asignaciones: AsignacionParticion[];
}

/** OffsetParticionResponse */
export interface OffsetParticionGrupo {
  topico: string;
  particion: number;
  offsetComprometido: number;
  /** -1 si no se pudo leer el log-end offset. */
  logEndOffset: number;
  lag: number;
}

/** GET /consumer-groups/{groupId} → ConsumerGroupDetalleResponse */
export interface ConsumerGroupDetalle {
  groupId: string;
  estado: EstadoConsumerGroup;
  /** "id@host:puerto" del broker coordinador; null si no hay. */
  coordinador: string | null;
  estrategiaAsignacion: string | null;
  miembros: MiembroGrupo[];
  offsets: OffsetParticionGrupo[];
  lagTotal: number;
}

export type EstrategiaReset = 'EARLIEST' | 'LATEST' | 'OFFSET' | 'TIMESTAMP';

/** POST /consumer-groups/{groupId}/reset-offsets → ResetOffsetsRequest */
export interface ResetOffsetsRequest {
  topico: string;
  estrategia: EstrategiaReset;
  /** Offset absoluto (OFFSET) o epoch millis / ISO-8601 (TIMESTAMP), como texto. Ignorado en EARLIEST/LATEST. */
  valor?: string | null;
}

/** OffsetReseteadoResponse */
export interface OffsetReseteado {
  particion: number;
  /** null si el grupo no tenía offset comprometido en esa partición. */
  offsetAnterior: number | null;
  offsetNuevo: number;
}

/** Respuesta del reset → ResetOffsetsResponse */
export interface ResultadoResetOffsets {
  groupId: string;
  topico: string;
  estrategia: EstrategiaReset;
  particiones: OffsetReseteado[];
}
