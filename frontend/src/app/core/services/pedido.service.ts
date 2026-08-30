import { HttpClient } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from '../../../environments/environment';
import { Cliente, PedidoRequest, PedidoResponse, Producto } from '../models/pedido.model';

/**
 * El MsalInterceptor (registrado en app.config.ts) adjunta el Bearer token
 * automáticamente a cada request cuya URL empiece con environment.apiBaseUrl,
 * así que acá no se toca ningún header manualmente.
 */
@Injectable({ providedIn: 'root' })
export class PedidoService {
  private readonly baseUrl = environment.apiBaseUrl;

  constructor(private http: HttpClient) {}

  listar(): Observable<PedidoResponse[]> {
    return this.http.get<PedidoResponse[]>(`${this.baseUrl}/pedidos`);
  }

  obtener(id: number): Observable<PedidoResponse> {
    return this.http.get<PedidoResponse>(`${this.baseUrl}/pedidos/${id}`);
  }

  crear(request: PedidoRequest): Observable<PedidoResponse> {
    return this.http.post<PedidoResponse>(`${this.baseUrl}/pedidos`, request);
  }

  actualizarEstado(id: number, estado: string): Observable<PedidoResponse> {
    return this.http.put<PedidoResponse>(`${this.baseUrl}/pedidos/${id}/estado`, { estado });
  }

  eliminar(id: number): Observable<void> {
    return this.http.delete<void>(`${this.baseUrl}/pedidos/${id}`);
  }

  listarClientes(): Observable<Cliente[]> {
    return this.http.get<Cliente[]>(`${this.baseUrl}/clientes`);
  }

  listarProductos(): Observable<Producto[]> {
    return this.http.get<Producto[]>(`${this.baseUrl}/productos`);
  }
}
