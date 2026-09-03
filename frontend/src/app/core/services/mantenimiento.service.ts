import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { EstadoMantenimiento, MantenimientoRequest, MantenimientoResponse } from '../models/reporte.model';
import { DemoStoreService } from '../demo/demo-store.service';

/** Todos los endpoints de /mantenimientos son exclusivos de Admin (ver MantenimientoController). */
@Injectable({ providedIn: 'root' })
export class MantenimientoService {
  private readonly baseUrl = environment.areasApiBaseUrl;
  private readonly demo = environment.demo === true;

  constructor(private http: HttpClient, private store: DemoStoreService) {}

  listar(): Observable<MantenimientoResponse[]> {
    if (this.demo) return this.store.listarMantenimientos();
    return this.http.get<MantenimientoResponse[]>(`${this.baseUrl}/mantenimientos`);
  }

  programar(request: MantenimientoRequest): Observable<MantenimientoResponse> {
    if (this.demo) return this.store.programarMantenimiento(request);
    return this.http.post<MantenimientoResponse>(`${this.baseUrl}/mantenimientos`, request);
  }

  actualizarEstado(id: number, estado: EstadoMantenimiento): Observable<MantenimientoResponse> {
    if (this.demo) return this.store.actualizarEstadoMantenimiento(id, estado);
    return this.http.patch<MantenimientoResponse>(`${this.baseUrl}/mantenimientos/${id}/estado`, { estado });
  }
}
