package com.pedidos360.areas.repository;

import com.pedidos360.areas.entity.AreaVerde;
import com.pedidos360.areas.entity.EstadoAreaVerde;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AreaVerdeRepository extends JpaRepository<AreaVerde, Long> {

    /** Áreas cuyo estado es distinto del indicado (se usa para ocultar las INACTIVA al Ciudadano). */
    List<AreaVerde> findByEstadoNot(EstadoAreaVerde estado);
}
