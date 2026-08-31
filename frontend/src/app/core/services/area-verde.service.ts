import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { AreaVerde } from '../models/reporte.model';

@Injectable({ providedIn: 'root' })
export class AreaVerdeService {
  private readonly baseUrl = environment.apiBaseUrl;

  constructor(private http: HttpClient) {}

  listar(): Observable<AreaVerde[]> {
    return this.http.get<AreaVerde[]>(`${this.baseUrl}/areas-verdes`);
  }

  crear(areaVerde: Partial<AreaVerde>): Observable<AreaVerde> {
    return this.http.post<AreaVerde>(`${this.baseUrl}/areas-verdes`, areaVerde);
  }
}
