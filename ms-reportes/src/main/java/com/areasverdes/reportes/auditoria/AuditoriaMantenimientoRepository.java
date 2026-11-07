package com.areasverdes.reportes.auditoria;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AuditoriaMantenimientoRepository extends JpaRepository<AuditoriaMantenimiento, Long> {

    boolean existsByEventId(String eventId);

    /** Los más recientes primero. */
    List<AuditoriaMantenimiento> findAllByOrderByIdDesc(Pageable pageable);
}
