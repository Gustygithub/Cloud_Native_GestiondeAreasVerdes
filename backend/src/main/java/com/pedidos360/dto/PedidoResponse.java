package com.pedidos360.dto;

import com.pedidos360.entity.EstadoPedido;
import com.pedidos360.entity.Pedido;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public class PedidoResponse {

    private Long id;
    private Long clienteId;
    private String clienteNombre;
    private EstadoPedido estado;
    private Instant fechaCreacion;
    private String creadoPor;
    private BigDecimal total;
    private List<ItemResponse> items;

    public static PedidoResponse from(Pedido pedido) {
        PedidoResponse response = new PedidoResponse();
        response.id = pedido.getId();
        response.clienteId = pedido.getCliente().getId();
        response.clienteNombre = pedido.getCliente().getNombre();
        response.estado = pedido.getEstado();
        response.fechaCreacion = pedido.getFechaCreacion();
        response.creadoPor = pedido.getCreadoPor();
        response.total = pedido.getTotal();
        response.items = pedido.getItems().stream().map(item -> {
            ItemResponse itemResponse = new ItemResponse();
            itemResponse.productoId = item.getProducto().getId();
            itemResponse.productoNombre = item.getProducto().getNombre();
            itemResponse.cantidad = item.getCantidad();
            itemResponse.precioUnitario = item.getPrecioUnitario();
            itemResponse.subtotal = item.getSubtotal();
            return itemResponse;
        }).toList();
        return response;
    }

    public Long getId() {
        return id;
    }

    public Long getClienteId() {
        return clienteId;
    }

    public String getClienteNombre() {
        return clienteNombre;
    }

    public EstadoPedido getEstado() {
        return estado;
    }

    public Instant getFechaCreacion() {
        return fechaCreacion;
    }

    public String getCreadoPor() {
        return creadoPor;
    }

    public BigDecimal getTotal() {
        return total;
    }

    public List<ItemResponse> getItems() {
        return items;
    }

    public static class ItemResponse {
        private Long productoId;
        private String productoNombre;
        private Integer cantidad;
        private BigDecimal precioUnitario;
        private BigDecimal subtotal;

        public Long getProductoId() {
            return productoId;
        }

        public String getProductoNombre() {
            return productoNombre;
        }

        public Integer getCantidad() {
            return cantidad;
        }

        public BigDecimal getPrecioUnitario() {
            return precioUnitario;
        }

        public BigDecimal getSubtotal() {
            return subtotal;
        }
    }
}
