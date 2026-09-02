package com.pedidos360.reportes.repository;

import com.pedidos360.reportes.entity.Reporte;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface ReporteRepository extends JpaRepository<Reporte, Long> {
    List<Reporte> findByCiudadanoEmail(String email);
    List<Reporte> findByIdIn(List<Long> ids);
}
