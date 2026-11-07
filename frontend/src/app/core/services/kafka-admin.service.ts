import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, defer, of, throwError } from 'rxjs';
import { delay } from 'rxjs/operators';
import { environment } from '../../../environments/environment';
import { DemoKafkaService, ErrorDemo, errorHttpDemo } from '../demo/demo-kafka.service';
import {
  ActualizarConfigsRequest, AumentarParticionesRequest, ClusterInfo, ConfigsActualizadas, ConsumerGroupDetalle,
  ConsumerGroupResumen, CrearTopicoRequest, ParticionesActualizadas, ResetOffsetsRequest, ResultadoResetOffsets,
  TopicoCreado, TopicoDetalle, TopicoResumen, VerificacionPlataforma
} from '../models/kafka.model';

/**
 * Administración del clúster Kafka a través de ms-kafka-admin (solo Admin).
 * En modo demo responde con DemoKafkaService, cuyos offsets y lag avanzan en el tiempo.
 */
@Injectable({ providedIn: 'root' })
export class KafkaAdminService {
  private readonly baseUrl = environment.kafkaAdminApiBaseUrl;
  private readonly demo = environment.demo === true;

  constructor(private http: HttpClient, private demoKafka: DemoKafkaService) {}

  cluster(): Observable<ClusterInfo> {
    if (this.demo) return this.simular(() => this.demoKafka.cluster());
    return this.http.get<ClusterInfo>(`${this.baseUrl}/cluster`);
  }

  /* ---------------- Tópicos ---------------- */

  /** Incluye los internos (__consumer_offsets...): el panel decide si mostrarlos. */
  listarTopicos(): Observable<TopicoResumen[]> {
    if (this.demo) return this.simular(() => this.demoKafka.listarTopicos());
    return this.http.get<TopicoResumen[]>(`${this.baseUrl}/topics`, { params: { incluirInternos: true } });
  }

  detalleTopico(nombre: string): Observable<TopicoDetalle> {
    if (this.demo) return this.simular(() => this.demoKafka.detalleTopico(nombre));
    return this.http.get<TopicoDetalle>(`${this.baseUrl}/topics/${encodeURIComponent(nombre)}`);
  }

  crearTopico(req: CrearTopicoRequest): Observable<TopicoCreado> {
    if (this.demo) return this.simular(() => this.demoKafka.crearTopico(req));
    return this.http.post<TopicoCreado>(`${this.baseUrl}/topics`, req);
  }

  /** El cuerpo es el mapa plano clave → valor; null restablece la config a su valor por defecto. */
  actualizarConfigs(nombre: string, configs: ActualizarConfigsRequest): Observable<ConfigsActualizadas> {
    if (this.demo) return this.simular(() => this.demoKafka.actualizarConfigs(nombre, configs));
    return this.http.patch<ConfigsActualizadas>(`${this.baseUrl}/topics/${encodeURIComponent(nombre)}/configs`, configs);
  }

  /** total = cantidad final de particiones (Kafka solo permite aumentarla). */
  aumentarParticiones(nombre: string, total: number): Observable<ParticionesActualizadas> {
    if (this.demo) return this.simular(() => this.demoKafka.aumentarParticiones(nombre, total));
    const cuerpo: AumentarParticionesRequest = { total };
    return this.http.post<ParticionesActualizadas>(`${this.baseUrl}/topics/${encodeURIComponent(nombre)}/particiones`, cuerpo);
  }

  eliminarTopico(nombre: string): Observable<void> {
    if (this.demo) return this.simular(() => (this.demoKafka.eliminarTopico(nombre) ? undefined : null));
    return this.http.delete<void>(`${this.baseUrl}/topics/${encodeURIComponent(nombre)}`);
  }

  /**
   * GET /topics/plataforma/verificacion: compara los tópicos del contrato (kafka-admin.plataforma)
   * con el clúster (existencia, particiones, réplicas, configs y DLT con las particiones del origen).
   */
  verificarPlataforma(): Observable<VerificacionPlataforma> {
    if (this.demo) return this.simular(() => this.demoKafka.verificarPlataforma());
    return this.http.get<VerificacionPlataforma>(`${this.baseUrl}/topics/plataforma/verificacion`);
  }

  /* ---------------- Consumer groups ---------------- */

  listarGrupos(): Observable<ConsumerGroupResumen[]> {
    if (this.demo) return this.simular(() => this.demoKafka.listarGrupos());
    return this.http.get<ConsumerGroupResumen[]>(`${this.baseUrl}/consumer-groups`);
  }

  detalleGrupo(groupId: string): Observable<ConsumerGroupDetalle> {
    if (this.demo) return this.simular(() => this.demoKafka.detalleGrupo(groupId));
    return this.http.get<ConsumerGroupDetalle>(`${this.baseUrl}/consumer-groups/${encodeURIComponent(groupId)}`);
  }

  /** El grupo debe estar vacío (sin consumidores activos); si no, el backend responde 409. */
  resetOffsets(groupId: string, req: ResetOffsetsRequest): Observable<ResultadoResetOffsets> {
    if (this.demo) return this.simular(() => this.demoKafka.resetOffsets(groupId, req));
    return this.http.post<ResultadoResetOffsets>(`${this.baseUrl}/consumer-groups/${encodeURIComponent(groupId)}/reset-offsets`, req);
  }

  eliminarGrupo(groupId: string): Observable<void> {
    if (this.demo) return this.simular(() => (this.demoKafka.eliminarGrupo(groupId) ? undefined : null));
    return this.http.delete<void>(`${this.baseUrl}/consumer-groups/${encodeURIComponent(groupId)}`);
  }

  /**
   * Ejecuta la operación demo; null = 404 y una excepción = el status que traiga (ErrorDemo) o 409,
   * con el mismo cuerpo ErrorResponse {timestamp, status, error, message} que el backend.
   */
  private simular<T>(fn: () => T | null): Observable<T> {
    return defer(() => {
      try {
        const r = fn();
        if (r === null) return throwError(() => errorHttpDemo(404, 'El recurso no existe (demo)'));
        return of(r).pipe(delay(120));
      } catch (e) {
        const status = e instanceof ErrorDemo ? e.status : 409;
        return throwError(() => errorHttpDemo(status, (e as Error).message));
      }
    });
  }
}
