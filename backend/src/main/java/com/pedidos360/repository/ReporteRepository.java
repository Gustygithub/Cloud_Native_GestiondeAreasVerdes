package com.pedidos360.repository;

import com.pedidos360.entity.Reporte;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ReporteRepository extends JpaRepository<Reporte, Long> {
    List<Reporte> findByCiudadanoEmail(String email);
}
