package com.pedidos360.service;

import com.pedidos360.dto.ItemPedidoRequest;
import com.pedidos360.dto.PedidoRequest;
import com.pedidos360.entity.*;
import com.pedidos360.repository.ClienteRepository;
import com.pedidos360.repository.PedidoRepository;
import com.pedidos360.repository.ProductoRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class PedidoService {

    private final PedidoRepository pedidoRepository;
    private final ClienteRepository clienteRepository;
    private final ProductoRepository productoRepository;

    public PedidoService(PedidoRepository pedidoRepository,
                          ClienteRepository clienteRepository,
                          ProductoRepository productoRepository) {
        this.pedidoRepository = pedidoRepository;
        this.clienteRepository = clienteRepository;
        this.productoRepository = productoRepository;
    }

    @Transactional
    public Pedido crearPedido(PedidoRequest request, String creadoPor) {
        Cliente cliente = clienteRepository.findById(request.getClienteId())
                .orElseThrow(() -> new EntityNotFoundException("Cliente no encontrado: " + request.getClienteId()));

        Pedido pedido = new Pedido();
        pedido.setCliente(cliente);
        pedido.setCreadoPor(creadoPor);

        for (ItemPedidoRequest itemRequest : request.getItems()) {
            Producto producto = productoRepository.findById(itemRequest.getProductoId())
                    .orElseThrow(() -> new EntityNotFoundException("Producto no encontrado: " + itemRequest.getProductoId()));

            if (producto.getStock() < itemRequest.getCantidad()) {
                throw new StockInsuficienteException(producto.getNombre());
            }
            producto.setStock(producto.getStock() - itemRequest.getCantidad());
            productoRepository.save(producto);

            pedido.addItem(new ItemPedido(producto, itemRequest.getCantidad(), producto.getPrecio()));
        }

        return pedidoRepository.save(pedido);
    }

    public List<Pedido> listarPedidos() {
        return pedidoRepository.findAll();
    }

    public Pedido obtenerPedido(Long id) {
        return pedidoRepository.findById(id).orElseThrow(() -> new PedidoNotFoundException(id));
    }

    @Transactional
    public Pedido actualizarEstado(Long id, EstadoPedido nuevoEstado) {
        Pedido pedido = obtenerPedido(id);
        pedido.setEstado(nuevoEstado);
        return pedidoRepository.save(pedido);
    }

    @Transactional
    public void eliminarPedido(Long id) {
        if (!pedidoRepository.existsById(id)) {
            throw new PedidoNotFoundException(id);
        }
        pedidoRepository.deleteById(id);
    }
}
