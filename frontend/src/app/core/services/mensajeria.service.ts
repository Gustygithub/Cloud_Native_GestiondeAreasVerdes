import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, of } from 'rxjs';
import { delay } from 'rxjs/operators';
import { environment } from '../../../environments/environment';
import { EstadoMensajeria, EstadoSimulacion, MensajeDlq, OutboxResumen, ResultadoReproceso, ServicioOutbox } from '../models/mensajeria.model';

/**
 * Administración de la mensajería RabbitMQ (ms-reportes). Todos los endpoints son de Admin
 * (ver DlqAdminController / MensajeriaController / SimulacionFallaController).
 */
@Injectable({ providedIn: 'root' })
export class MensajeriaService {
  private readonly baseUrl = `${environment.reportesApiBaseUrl}/admin`;
  private readonly demo = environment.demo === true;

  constructor(private http: HttpClient) {}

  estado(): Observable<EstadoMensajeria> {
    if (this.demo) {
      return of<EstadoMensajeria>({ revisadoEn: null, brokerDisponible: true, colas: [], alertas: [] }).pipe(delay(120));
    }
    return this.http.get<EstadoMensajeria>(`${this.baseUrl}/mensajeria/estado`);
  }

  /** Cantidad de mensajes en la DLQ. */
  contarDlq(): Observable<{ cola: string; mensajes: number }> {
    if (this.demo) return of({ cola: 'areas.mantenimiento.dlq', mensajes: 0 }).pipe(delay(120));
    return this.http.get<{ cola: string; mensajes: number }>(`${this.baseUrl}/dlq/count`);
  }

  /** Lista mensajes de la DLQ sin consumirlos. */
  listarDlq(limit = 20): Observable<MensajeDlq[]> {
    if (this.demo) return of<MensajeDlq[]>([]).pipe(delay(120));
    return this.http.get<MensajeDlq[]>(`${this.baseUrl}/dlq`, { params: { limit } });
  }

  reprocesar(limit = 500): Observable<ResultadoReproceso> {
    if (this.demo) return of<ResultadoReproceso>({ reprocesados: 0, omitidos: 0 }).pipe(delay(120));
    return this.http.post<ResultadoReproceso>(`${this.baseUrl}/dlq/reprocesar`, null, { params: { limit } });
  }

  purgar(): Observable<{ eliminados: number }> {
    if (this.demo) return of({ eliminados: 0 }).pipe(delay(120));
    return this.http.delete<{ eliminados: number }>(`${this.baseUrl}/dlq`);
  }

  /** Outbox de un microservicio (cada uno tiene el suyo, en su propia base). */
  outbox(servicio: ServicioOutbox): Observable<OutboxResumen> {
    if (this.demo) {
      return of<OutboxResumen>({
        servicio, conteo: { PENDIENTE: 0, ENVIADO: 0, FALLIDO: 0 }, pendientesAntiguos: 0, pendientesYFallidos: [], ultimos: [],
        ultimosEnviados: []
      }).pipe(delay(120));
    }
    return this.http.get<OutboxResumen>(`${this.baseOutbox(servicio)}/admin/outbox`);
  }

  /** Vuelve los FALLIDO de ese microservicio a PENDIENTE. */
  reintentarFallidosOutbox(servicio: ServicioOutbox): Observable<{ reintentados: number }> {
    if (this.demo) return of({ reintentados: 0 }).pipe(delay(120));
    return this.http.post<{ reintentados: number }>(`${this.baseOutbox(servicio)}/admin/outbox/reintentar-fallidos`, null);
  }

  private baseOutbox(servicio: ServicioOutbox): string {
    return servicio === 'ms-areas' ? environment.areasApiBaseUrl : environment.reportesApiBaseUrl;
  }

  /** Solo existe con el perfil "local" del backend: si falla, el toggle se oculta. */
  estadoSimulacion(): Observable<EstadoSimulacion> {
    if (this.demo) return of<EstadoSimulacion>({ activo: false }).pipe(delay(120));
    return this.http.get<EstadoSimulacion>(`${this.baseUrl}/dlq/simular-falla`);
  }

  simularFalla(activo: boolean): Observable<EstadoSimulacion> {
    if (this.demo) return of<EstadoSimulacion>({ activo }).pipe(delay(120));
    return this.http.post<EstadoSimulacion>(`${this.baseUrl}/dlq/simular-falla`, null, { params: { activo } });
  }
}
