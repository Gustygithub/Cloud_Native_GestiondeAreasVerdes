import { ErrorResponse } from '../models/kafka.model';

/**
 * Traduce un error HTTP de ms-kafka-admin / ms-metricas a un texto legible.
 *
 * Ambos backends responden los errores con ErrorResponse {timestamp, status, error, message}
 * (GlobalExceptionHandler y RestAuthEntryPoint). El `message` ya viene en español y explica la causa
 * (p. ej. "'areasverdes.reportes.eventos' es parte de la plataforma de streaming...: no se puede eliminar"),
 * así que se muestra tal cual, precedido por una etiqueta según el status:
 * - 400: validación ("total: debe ser al menos 1, nombre: solo admite...") → una causa por campo.
 * - 409: tópico protegido / grupo con consumidores activos / simulador ya en ejecución.
 * - 503: clúster Kafka caído o integración Kafka deshabilitada.
 */
export function mensajeErrorBackend(err: unknown, servicio: string): string {
  if (err instanceof Error && !(err as { status?: number }).status) return err.message;
  const e = (err ?? {}) as { status?: number; message?: string; error?: unknown };
  const cuerpo = cuerpoError(e.error);
  const detalle = cuerpo?.message?.trim() || '';

  switch (e.status) {
    case 0:
      return `No hay conexión con ${servicio} (servicio caído o bloqueado por CORS).`;
    case 400:
      return detalle ? `Datos inválidos: ${detalle}.` : 'Solicitud inválida (400).';
    case 401:
      return detalle ? `Sesión no válida: ${detalle}` : 'Tu sesión expiró o no es válida (401). Vuelve a iniciar sesión.';
    case 403:
      return 'No tienes permiso para esta acción (403): se requiere el rol Admin.';
    case 404:
      return detalle || 'No encontrado (404).';
    case 409:
      return detalle ? `Operación rechazada: ${detalle}` : 'Conflicto con el estado actual (409).';
    case 503:
      return detalle ? `Kafka no disponible: ${detalle}` : `Kafka no está disponible en este momento (503).`;
    default:
      if (detalle) return detalle;
      if (e.status && e.status >= 500) return `Error interno de ${servicio} (${e.status}).`;
      return `Ocurrió un error al comunicarse con ${servicio}.`;
  }
}

/** El cuerpo puede llegar como objeto (JSON) o como texto (responseType 'text' o proxy). */
function cuerpoError(error: unknown): Partial<ErrorResponse> | null {
  if (!error) return null;
  if (typeof error === 'string') {
    try {
      const parseado = JSON.parse(error) as unknown;
      return typeof parseado === 'object' && parseado !== null ? (parseado as Partial<ErrorResponse>) : null;
    } catch {
      return error.trim() && !error.trimStart().startsWith('<') ? { message: error.trim() } : null;
    }
  }
  return typeof error === 'object' ? (error as Partial<ErrorResponse>) : null;
}
