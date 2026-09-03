import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AreaVerde } from '../models/reporte.model';
import { DemoStoreService } from '../demo/demo-store.service';
import { AuthService } from './auth.service';

@Injectable({ providedIn: 'root' })
export class AreaVerdeService {
  private readonly baseUrl = environment.areasApiBaseUrl;
  private readonly demo = environment.demo === true;

  constructor(
    private http: HttpClient,
    private store: DemoStoreService,
    private auth: AuthService
  ) {}

  listar(): Observable<AreaVerde[]> {
    // En demo replica el filtro del backend: el Ciudadano no ve áreas deshabilitadas (RF03).
    if (this.demo) return this.store.listarAreas(this.auth.hasRole('Admin'));
    return this.http.get<AreaVerde[]>(`${this.baseUrl}/areas-verdes`);
  }

  crear(areaVerde: Partial<AreaVerde>): Observable<AreaVerde> {
    if (this.demo) return this.store.crearArea(areaVerde);
    return this.http.post<AreaVerde>(`${this.baseUrl}/areas-verdes`, areaVerde);
  }

  /** RF06: deshabilitar (soft-disable) un área verde. */
  deshabilitar(id: number): Observable<AreaVerde> {
    if (this.demo) return this.store.cambiarHabilitacionArea(id, false);
    return this.http.patch<AreaVerde>(`${this.baseUrl}/areas-verdes/${id}/deshabilitar`, {});
  }

  /** Reactivar un área previamente deshabilitada. */
  habilitar(id: number): Observable<AreaVerde> {
    if (this.demo) return this.store.cambiarHabilitacionArea(id, true);
    return this.http.patch<AreaVerde>(`${this.baseUrl}/areas-verdes/${id}/habilitar`, {});
  }
}
