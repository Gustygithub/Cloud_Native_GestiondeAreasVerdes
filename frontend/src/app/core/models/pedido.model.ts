export type EstadoPedido = 'PENDIENTE' | 'EN_PROCESO' | 'ENTREGADO' | 'CANCELADO';

export interface ItemPedidoRequest {
  productoId: number;
  cantidad: number;
}

export interface PedidoRequest {
  clienteId: number;
  items: ItemPedidoRequest[];
}

export interface ItemPedidoResponse {
  productoId: number;
  productoNombre: string;
  cantidad: number;
  precioUnitario: number;
  subtotal: number;
}

export interface PedidoResponse {
  id: number;
  clienteId: number;
  clienteNombre: string;
  estado: EstadoPedido;
  fechaCreacion: string;
  creadoPor: string;
  total: number;
  items: ItemPedidoResponse[];
}

export interface Cliente {
  id: number;
  nombre: string;
  email: string;
  telefono?: string;
}

export interface Producto {
  id: number;
  nombre: string;
  precio: number;
  stock: number;
}
