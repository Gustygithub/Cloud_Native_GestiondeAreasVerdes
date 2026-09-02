package com.areasverdes.reportes.repository;

import com.areasverdes.reportes.entity.Ciudadano;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface CiudadanoRepository extends JpaRepository<Ciudadano, Long> {
    Optional<Ciudadano> findByEmail(String email);
}
