import { CommonModule } from '@angular/common';
import { Component, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthService } from '../../core/services/auth.service';
import { PedidoService } from '../../core/services/pedido.service';
import { Cliente, PedidoResponse, Producto } from '../../core/models/pedido.model';

@Component({
  selector: 'app-pedidos',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './pedidos.component.html',
  styleUrl: './pedidos.component.scss'
})
export class PedidosComponent implements OnInit {
  pedidos: PedidoResponse[] = [];
  clientes: Cliente[] = [];
  productos: Producto[] = [];

  nuevoClienteId: number | null = null;
  nuevoProductoId: number | null = null;
  nuevaCantidad = 1;

  cargando = false;
  error = '';

  constructor(
    private pedidoService: PedidoService,
    public auth: AuthService
  ) {}

  ngOnInit(): void {
    this.cargarPedidos();
    this.pedidoService.listarClientes().subscribe((clientes) => (this.clientes = clientes));
    this.pedidoService.listarProductos().subscribe((productos) => (this.productos = productos));
  }

  get puedeCrear(): boolean {
    return this.auth.hasRole('Admin') || this.auth.hasRole('Operador');
  }

  get puedeEliminar(): boolean {
    return this.auth.hasRole('Admin');
  }

  cargarPedidos(): void {
    this.cargando = true;
    this.pedidoService.listar().subscribe({
      next: (pedidos) => {
        this.pedidos = pedidos;
        this.cargando = false;
      },
      error: (err) => {
        this.error = this.mensajeError(err);
        this.cargando = false;
      }
    });
  }

  crearPedido(): void {
    if (!this.nuevoClienteId || !this.nuevoProductoId || this.nuevaCantidad < 1) {
      return;
    }
    this.pedidoService
      .crear({
        clienteId: this.nuevoClienteId,
        items: [{ productoId: this.nuevoProductoId, cantidad: this.nuevaCantidad }]
      })
      .subscribe({
        next: () => {
          this.nuevoClienteId = null;
          this.nuevoProductoId = null;
          this.nuevaCantidad = 1;
          this.cargarPedidos();
        },
        error: (err) => (this.error = this.mensajeError(err))
      });
  }

  eliminarPedido(id: number): void {
    this.pedidoService.eliminar(id).subscribe({
      next: () => this.cargarPedidos(),
      error: (err) => (this.error = this.mensajeError(err))
    });
  }

  private mensajeError(err: unknown): string {
    const httpError = err as { status?: number };
    if (httpError.status === 401) {
      return 'Sesión inválida o expirada (401). Volvé a iniciar sesión.';
    }
    if (httpError.status === 403) {
      return 'No tenés permiso para esta acción (403).';
    }
    return 'Ocurrió un error al comunicarse con el backend.';
  }
}
