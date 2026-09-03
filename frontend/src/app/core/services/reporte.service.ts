import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { EstadoReporte, ReporteRequest, ReporteResponse } from '../models/reporte.model';
import { DemoStoreService } from '../demo/demo-store.service';
import { AuthService } from './auth.service';

/**
 * El MsalInterceptor (registrado en app.config.ts) adjunta el Bearer token
 * automáticamente a cada request cuya URL empiece con environment.reportesApiBaseUrl.
 * En modo demo (environment.demo) se usa un almacén en memoria en vez del backend.
 */
@Injectable({ providedIn: 'root' })
export class ReporteService {
  private readonly baseUrl = environment.reportesApiBaseUrl;
  private readonly demo = environment.demo === true;

  constructor(
    private http: HttpClient,
    private store: DemoStoreService,
    private auth: AuthService
  ) {}

  crear(request: ReporteRequest): Observable<ReporteResponse> {
    if (this.demo) return this.store.crearReporte(request, this.auth.email, this.auth.displayName);
    return this.http.post<ReporteResponse>(`${this.baseUrl}/reportes`, request);
  }

  /** Reportes del ciudadano autenticado (filtrados en el backend por el email del token). */
  misReportes(): Observable<ReporteResponse[]> {
    if (this.demo) return this.store.misReportes(this.auth.email);
    return this.http.get<ReporteResponse[]>(`${this.baseUrl}/reportes/mios`);
  }

  /** Todos los reportes: solo Admin. */
  listarTodos(): Observable<ReporteResponse[]> {
    if (this.demo) return this.store.listarReportes();
    return this.http.get<ReporteResponse[]>(`${this.baseUrl}/reportes`);
  }

  actualizarEstado(id: number, estado: EstadoReporte): Observable<ReporteResponse> {
    if (this.demo) return this.store.actualizarEstadoReporte(id, estado);
    return this.http.patch<ReporteResponse>(`${this.baseUrl}/reportes/${id}/estado`, { estado });
  }
}
