package com.pedidos360.controller;

import com.pedidos360.dto.EstadoUpdateRequest;
import com.pedidos360.dto.PedidoRequest;
import com.pedidos360.dto.PedidoResponse;
import com.pedidos360.entity.Pedido;
import com.pedidos360.service.PedidoService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/pedidos")
public class PedidoController {

    private final PedidoService pedidoService;

    public PedidoController(PedidoService pedidoService) {
        this.pedidoService = pedidoService;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('ROLE_Admin', 'ROLE_Operador')")
    public List<PedidoResponse> listar() {
        return pedidoService.listarPedidos().stream().map(PedidoResponse::from).toList();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_Admin', 'ROLE_Operador')")
    public PedidoResponse obtener(@PathVariable Long id) {
        return PedidoResponse.from(pedidoService.obtenerPedido(id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyAuthority('ROLE_Admin', 'ROLE_Operador')")
    public PedidoResponse crear(@Valid @RequestBody PedidoRequest request, @AuthenticationPrincipal Jwt jwt) {
        Pedido pedido = pedidoService.crearPedido(request, extraerUsuario(jwt));
        return PedidoResponse.from(pedido);
    }

    @PutMapping("/{id}/estado")
    @PreAuthorize("hasAnyAuthority('ROLE_Admin', 'ROLE_Operador')")
    public PedidoResponse actualizarEstado(@PathVariable Long id, @Valid @RequestBody EstadoUpdateRequest request) {
        return PedidoResponse.from(pedidoService.actualizarEstado(id, request.getEstado()));
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('ROLE_Admin')")
    public void eliminar(@PathVariable Long id) {
        pedidoService.eliminarPedido(id);
    }

    private String extraerUsuario(Jwt jwt) {
        if (jwt == null) {
            return "desconocido";
        }
        String preferredUsername = jwt.getClaimAsString("preferred_username");
        return preferredUsername != null ? preferredUsername : jwt.getSubject();
    }
}
