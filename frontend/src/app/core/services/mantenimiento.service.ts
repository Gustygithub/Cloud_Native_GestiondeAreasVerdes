import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { EstadoMantenimiento, MantenimientoRequest, MantenimientoResponse } from '../models/reporte.model';

/** Todos los endpoints de /mantenimientos son exclusivos de Admin (ver MantenimientoController). */
@Injectable({ providedIn: 'root' })
export class MantenimientoService {
  private readonly baseUrl = environment.apiBaseUrl;

  constructor(private http: HttpClient) {}

  listar(): Observable<MantenimientoResponse[]> {
    return this.http.get<MantenimientoResponse[]>(`${this.baseUrl}/mantenimientos`);
  }

  programar(request: MantenimientoRequest): Observable<MantenimientoResponse> {
    return this.http.post<MantenimientoResponse>(`${this.baseUrl}/mantenimientos`, request);
  }

  actualizarEstado(id: number, estado: EstadoMantenimiento): Observable<MantenimientoResponse> {
    return this.http.patch<MantenimientoResponse>(`${this.baseUrl}/mantenimientos/${id}/estado`, { estado });
  }
}
