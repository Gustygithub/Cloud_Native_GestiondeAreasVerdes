package com.pedidos360.service;

import com.pedidos360.dto.ItemPedidoRequest;
import com.pedidos360.dto.PedidoRequest;
import com.pedidos360.entity.Cliente;
import com.pedidos360.entity.Pedido;
import com.pedidos360.entity.Producto;
import com.pedidos360.repository.ClienteRepository;
import com.pedidos360.repository.PedidoRepository;
import com.pedidos360.repository.ProductoRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PedidoServiceTest {

    @Mock
    private PedidoRepository pedidoRepository;
    @Mock
    private ClienteRepository clienteRepository;
    @Mock
    private ProductoRepository productoRepository;

    @InjectMocks
    private PedidoService pedidoService;

    private Cliente cliente;
    private Producto producto;

    @BeforeEach
    void setUp() {
        cliente = new Cliente("Ana Torres", "ana@example.com", "+56911111111");
        cliente.setId(1L);

        producto = new Producto("Filtro de aire", new BigDecimal("15990"), 10);
        producto.setId(1L);
    }

    @Test
    void creaPedidoYDescuentaStock() {
        when(clienteRepository.findById(1L)).thenReturn(Optional.of(cliente));
        when(productoRepository.findById(1L)).thenReturn(Optional.of(producto));
        when(pedidoRepository.save(any(Pedido.class))).thenAnswer(inv -> inv.getArgument(0));

        PedidoRequest request = new PedidoRequest();
        request.setClienteId(1L);
        ItemPedidoRequest item = new ItemPedidoRequest();
        item.setProductoId(1L);
        item.setCantidad(3);
        request.setItems(List.of(item));

        Pedido pedido = pedidoService.crearPedido(request, "ana@example.com");

        assertThat(pedido.getItems()).hasSize(1);
        assertThat(pedido.getTotal()).isEqualByComparingTo(new BigDecimal("47970"));
        assertThat(producto.getStock()).isEqualTo(7);
        assertThat(pedido.getCreadoPor()).isEqualTo("ana@example.com");
    }

    @Test
    void rechazaPedidoSinStockSuficiente() {
        when(clienteRepository.findById(1L)).thenReturn(Optional.of(cliente));
        when(productoRepository.findById(1L)).thenReturn(Optional.of(producto));

        PedidoRequest request = new PedidoRequest();
        request.setClienteId(1L);
        ItemPedidoRequest item = new ItemPedidoRequest();
        item.setProductoId(1L);
        item.setCantidad(100);
        request.setItems(List.of(item));

        assertThatThrownBy(() -> pedidoService.crearPedido(request, "ana@example.com"))
                .isInstanceOf(StockInsuficienteException.class);
    }
}
