import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { EstadoReporte, ReporteRequest, ReporteResponse } from '../models/reporte.model';

/**
 * El MsalInterceptor (registrado en app.config.ts) adjunta el Bearer token
 * automáticamente a cada request cuya URL empiece con environment.apiBaseUrl.
 */
@Injectable({ providedIn: 'root' })
export class ReporteService {
  private readonly baseUrl = environment.apiBaseUrl;

  constructor(private http: HttpClient) {}

  crear(request: ReporteRequest): Observable<ReporteResponse> {
    return this.http.post<ReporteResponse>(`${this.baseUrl}/reportes`, request);
  }

  /** Reportes del ciudadano autenticado (filtrados en el backend por el email del token). */
  misReportes(): Observable<ReporteResponse[]> {
    return this.http.get<ReporteResponse[]>(`${this.baseUrl}/reportes/mios`);
  }

  /** Todos los reportes: solo Admin. */
  listarTodos(): Observable<ReporteResponse[]> {
    return this.http.get<ReporteResponse[]>(`${this.baseUrl}/reportes`);
  }

  actualizarEstado(id: number, estado: EstadoReporte): Observable<ReporteResponse> {
    return this.http.patch<ReporteResponse>(`${this.baseUrl}/reportes/${id}/estado`, { estado });
  }
}
