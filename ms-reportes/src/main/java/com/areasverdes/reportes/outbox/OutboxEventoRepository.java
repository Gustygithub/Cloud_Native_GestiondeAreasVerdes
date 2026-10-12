package com.areasverdes.reportes.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface OutboxEventoRepository extends JpaRepository<OutboxEvento, Long> {

    /** Lo que el relay revisa en cada pasada, en orden de creación (PENDIENTE y FALLIDO, que bloquea su agregado). */
    List<OutboxEvento> findTop200ByEstadoInOrderByIdAsc(Collection<EstadoOutbox> estados);

    long countByEstado(EstadoOutbox estado);

    long countByEstadoAndCreadoEnBefore(EstadoOutbox estado, Instant limite);

    List<OutboxEvento> findTop20ByOrderByIdDesc();

    /** Los últimos ENVIADOS por hora de envío (para el panel). */
    List<OutboxEvento> findTop5ByEstadoOrderByEnviadoEnDesc(EstadoOutbox estado);

    List<OutboxEvento> findTop50ByEstadoInOrderByIdAsc(Collection<EstadoOutbox> estados);

    @Transactional
    @Modifying
    @Query("update OutboxEvento e set e.estado = com.areasverdes.reportes.outbox.EstadoOutbox.PENDIENTE, "
            + "e.intentos = 0, e.proximoIntentoEn = null where e.estado = com.areasverdes.reportes.outbox.EstadoOutbox.FALLIDO")
    int reintentarFallidos();

    @Transactional
    @Modifying
    @Query("delete from OutboxEvento e where e.estado = :estado and e.enviadoEn < :limite")
    int borrarEnviadosAntesDe(@Param("estado") EstadoOutbox estado, @Param("limite") Instant limite);
}
