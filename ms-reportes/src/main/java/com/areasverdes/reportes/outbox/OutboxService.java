package com.areasverdes.reportes.outbox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Escritura y consulta del outbox. La publicación la hace OutboxRelay. */
@Service
public class OutboxService {

    private static final Logger log = LoggerFactory.getLogger(OutboxService.class);
    public static final String SERVICIO = "ms-reportes";

    private final OutboxEventoRepository repository;
    private final OutboxRelay relay;
    private final ObjectMapper objectMapper;
    private final OutboxProperties props;

    public OutboxService(OutboxEventoRepository repository, OutboxRelay relay, ObjectMapper objectMapper,
                         OutboxProperties props) {
        this.repository = repository;
        this.relay = relay;
        this.objectMapper = objectMapper;
        this.props = props;
    }

    /**
     * Guarda el evento en el outbox DENTRO de la transacción del caso de uso (MANDATORY: falla si no
     * hay una). Si la transacción hace rollback, el evento desaparece con ella. Tras el commit se
     * dispara el relay para publicarlo sin esperar al ciclo programado.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public OutboxEvento registrar(String exchange, String routingKey, Object evento, String agregado) {
        String payload;
        try {
            payload = objectMapper.writeValueAsString(evento);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("No se pudo serializar el evento " + evento, e);
        }
        OutboxEvento guardado = repository.save(
                new OutboxEvento(exchange, routingKey, payload, evento.getClass().getName(), agregado));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                relay.solicitarEnvio();
            }
        });
        log.info("[OUTBOX] Evento #{} registrado: {} ({})", guardado.getId(), routingKey, agregado);
        return guardado;
    }

    public OutboxResumen resumen() {
        Map<String, Long> conteo = new LinkedHashMap<>();
        for (EstadoOutbox estado : EstadoOutbox.values()) {
            conteo.put(estado.name(), repository.countByEstado(estado));
        }
        List<OutboxEventoDto> pendientesYFallidos = repository
                .findTop50ByEstadoInOrderByIdAsc(EnumSet.of(EstadoOutbox.PENDIENTE, EstadoOutbox.FALLIDO))
                .stream().map(OutboxEventoDto::from).toList();
        List<OutboxEventoDto> ultimos = repository.findTop20ByOrderByIdDesc().stream().map(OutboxEventoDto::from).toList();
        List<OutboxEventoDto> ultimosEnviados = repository.findTop5ByEstadoOrderByEnviadoEnDesc(EstadoOutbox.ENVIADO)
                .stream().map(OutboxEventoDto::from).toList();
        return new OutboxResumen(SERVICIO, conteo, pendientesAntiguos(), pendientesYFallidos, ultimos, ultimosEnviados);
    }

    /** PENDIENTE creados hace más de outbox.alerta-pendientes-ms. */
    public long pendientesAntiguos() {
        return repository.countByEstadoAndCreadoEnBefore(EstadoOutbox.PENDIENTE,
                Instant.now().minus(Duration.ofMillis(props.alertaPendientesMs())));
    }

    /** Vuelve los FALLIDO a PENDIENTE (intentos en 0) y dispara el relay. */
    public int reintentarFallidos() {
        int n = repository.reintentarFallidos();
        log.info("[OUTBOX] {} evento(s) FALLIDO vuelven a PENDIENTE", n);
        if (n > 0) {
            relay.solicitarEnvio();
        }
        return n;
    }

    /** Borra los ENVIADO con más de outbox.retencion-enviados-dias días. */
    @Scheduled(fixedDelayString = "${outbox.limpieza-intervalo-ms:3600000}", initialDelay = 60_000)
    public int limpiarEnviados() {
        if (!props.programadoHabilitado()) {
            return 0;
        }
        int borrados = repository.borrarEnviadosAntesDe(EstadoOutbox.ENVIADO,
                Instant.now().minus(Duration.ofDays(props.retencionEnviadosDias())));
        if (borrados > 0) {
            log.info("[OUTBOX] Limpieza: {} evento(s) ENVIADO con más de {} días borrados", borrados, props.retencionEnviadosDias());
        }
        return borrados;
    }
}
