package com.areasverdes.areas.controller;

import com.areasverdes.areas.entity.AreaVerde;
import com.areasverdes.areas.entity.EstadoAreaVerde;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import jakarta.persistence.EntityNotFoundException;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/areas-verdes")
public class AreaVerdeController {

    private final AreaVerdeRepository areaVerdeRepository;

    public AreaVerdeController(AreaVerdeRepository areaVerdeRepository) {
        this.areaVerdeRepository = areaVerdeRepository;
    }

    @GetMapping
    @PreAuthorize("hasAnyAuthority('ROLE_Admin', 'ROLE_Ciudadano')")
    public List<AreaVerde> listar(Authentication authentication) {
        // RF03: el Ciudadano solo ve áreas disponibles (no las deshabilitadas).
        // El Admin ve todas, incluidas las INACTIVA, para poder gestionarlas.
        boolean esAdmin = authentication.getAuthorities().stream()
                .anyMatch(a -> "ROLE_Admin".equals(a.getAuthority()));
        return esAdmin
                ? areaVerdeRepository.findAll()
                : areaVerdeRepository.findByEstadoNot(EstadoAreaVerde.INACTIVA);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('ROLE_Admin', 'ROLE_Ciudadano')")
    public AreaVerde obtener(@PathVariable Long id) {
        return areaVerdeRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Área verde no encontrada: " + id));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('ROLE_Admin')")
    public AreaVerde crear(@Valid @RequestBody AreaVerde areaVerde) {
        areaVerde.setId(null);
        return areaVerdeRepository.save(areaVerde);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('ROLE_Admin')")
    public AreaVerde actualizar(@PathVariable Long id, @Valid @RequestBody AreaVerde datos) {
        AreaVerde areaVerde = areaVerdeRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Área verde no encontrada: " + id));
        areaVerde.setNombre(datos.getNombre());
        areaVerde.setUbicacion(datos.getUbicacion());
        areaVerde.setTipo(datos.getTipo());
        areaVerde.setEstado(datos.getEstado());
        return areaVerdeRepository.save(areaVerde);
    }

    /** RF06: el Admin deshabilita un área verde (soft-disable, no se borra). */
    @PatchMapping("/{id}/deshabilitar")
    @PreAuthorize("hasAuthority('ROLE_Admin')")
    public AreaVerde deshabilitar(@PathVariable Long id) {
        AreaVerde areaVerde = areaVerdeRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Área verde no encontrada: " + id));
        areaVerde.setEstado(EstadoAreaVerde.INACTIVA);
        return areaVerdeRepository.save(areaVerde);
    }

    /** Reactivar un área previamente deshabilitada. */
    @PatchMapping("/{id}/habilitar")
    @PreAuthorize("hasAuthority('ROLE_Admin')")
    public AreaVerde habilitar(@PathVariable Long id) {
        AreaVerde areaVerde = areaVerdeRepository.findById(id)
                .orElseThrow(() -> new EntityNotFoundException("Área verde no encontrada: " + id));
        areaVerde.setEstado(EstadoAreaVerde.ACTIVA);
        return areaVerdeRepository.save(areaVerde);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('ROLE_Admin')")
    public void eliminar(@PathVariable Long id) {
        areaVerdeRepository.deleteById(id);
    }
}
