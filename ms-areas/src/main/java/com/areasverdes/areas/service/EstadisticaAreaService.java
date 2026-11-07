package com.areasverdes.areas.service;

import com.areasverdes.areas.dto.EstadisticaAreaResponse;
import com.areasverdes.areas.entity.AreaVerde;
import com.areasverdes.areas.entity.EstadisticaArea;
import com.areasverdes.areas.entity.EventoProcesado;
import com.areasverdes.areas.messaging.kafka.KafkaTopics;
import com.areasverdes.areas.messaging.kafka.ReporteKafkaEvent;
import com.areasverdes.areas.repository.AreaVerdeRepository;
import com.areasverdes.areas.repository.EstadisticaAreaRepository;
import com.areasverdes.areas.repository.EventoProcesadoRepository;
import jakarta.persistence.EntityNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Analítica histórica por área alimentada por el stream Kafka de reportes.
 *
 * Idempotente por eventId: el registro en evento_procesado y la actualización de la estadística
 * van en la MISMA transacción. Si dos entregas del mismo evento se cruzaran, la PK de
 * evento_procesado hace fallar el segundo commit; el reintento lo verá como DUPLICADO.
 *
 * No reemplaza ni duplica ReportesPendientesService (RabbitMQ): son lecturas distintas.
 */
@Service
public class EstadisticaAreaService {

    /** Qué pasó con un evento. */
    public enum Resultado { APLICADO, DUPLICADO, AREA_INEXISTENTE, SIN_CAMBIOS, IGNORADO_SIMULADOR }

    /** Origen de los eventos sintéticos que publica el simulador de ms-metricas (áreas 9001-9005). */
    public static final String ORIGEN_SIMULADOR = "simulador";

    private final EstadisticaAreaRepository estadisticaAreaRepository;
    private final EventoProcesadoRepository eventoProcesadoRepository;
    private final AreaVerdeRepository areaVerdeRepository;

    public EstadisticaAreaService(EstadisticaAreaRepository estadisticaAreaRepository,
                                  EventoProcesadoRepository eventoProcesadoRepository,
                                  AreaVerdeRepository areaVerdeRepository) {
        this.estadisticaAreaRepository = estadisticaAreaRepository;
        this.eventoProcesadoRepository = eventoProcesadoRepository;
        this.areaVerdeRepository = areaVerdeRepository;
    }

    /**
     * Aplica un evento ya validado. Un tipo de evento desconocido lanza IllegalArgumentException
     * (no reintentable → DLT).
     *
     * Los eventos del simulador de ms-metricas (origen "simulador") se ignoran ANTES de tocar la
     * BD: no son reportes reales y no deben dejar fila en evento_procesado. Un área que no existe
     * en ms-areas se confirma sin estadística y tampoco deja fila de idempotencia: reintentar no
     * lo arreglaría, no es un mensaje corrupto y una reentrega vuelve a dar AREA_INEXISTENTE sin
     * efecto alguno. En ambos casos el offset se confirma (sin DLT).
     */
    @Transactional
    public Resultado procesar(ReporteKafkaEvent evento) {
        if (esDelSimulador(evento)) {
            return Resultado.IGNORADO_SIMULADOR;
        }
        if (eventoProcesadoRepository.existsById(evento.eventId())) {
            return Resultado.DUPLICADO;
        }
        if (!ReporteKafkaEvent.REPORTE_CREADO.equals(evento.tipo())
                && !ReporteKafkaEvent.REPORTE_ESTADO_CAMBIADO.equals(evento.tipo())) {
            throw new IllegalArgumentException("Tipo de evento de reporte no soportado: " + evento.tipo());
        }

        if (!areaVerdeRepository.existsById(evento.areaVerdeId())) {
            return Resultado.AREA_INEXISTENTE;
        }

        Instant ahora = Instant.now();
        eventoProcesadoRepository.save(new EventoProcesado(evento.eventId(), KafkaTopics.GRUPO_REPORTES_SYNC, ahora));

        EstadisticaArea estadistica = estadisticaAreaRepository.findById(evento.areaVerdeId())
                .orElseGet(() -> new EstadisticaArea(evento.areaVerdeId()));

        boolean cambio = false;
        if (ReporteKafkaEvent.REPORTE_CREADO.equals(evento.tipo())) {
            estadistica.registrarRecibido(evento.occurredAt());
            cambio = true;
        } else if (ReporteKafkaEvent.ESTADO_RESUELTO.equals(evento.estadoNuevo())
                && !ReporteKafkaEvent.ESTADO_RESUELTO.equals(evento.estadoAnterior())) {
            estadistica.registrarResuelto();
            cambio = true;
        }
        estadistica.marcarEvento(evento.eventId(), ahora);
        estadisticaAreaRepository.save(estadistica);
        return cambio ? Resultado.APLICADO : Resultado.SIN_CAMBIOS;
    }

    static boolean esDelSimulador(ReporteKafkaEvent evento) {
        return evento.origen() != null && ORIGEN_SIMULADOR.equalsIgnoreCase(evento.origen().trim());
    }

    @Transactional(readOnly = true)
    public EstadisticaAreaResponse obtener(Long areaVerdeId) {
        AreaVerde area = areaVerdeRepository.findById(areaVerdeId)
                .orElseThrow(() -> new EntityNotFoundException("Área verde no encontrada: " + areaVerdeId));
        return EstadisticaAreaResponse.de(area, estadisticaAreaRepository.findById(areaVerdeId).orElse(null));
    }

    @Transactional(readOnly = true)
    public List<EstadisticaAreaResponse> listar() {
        Map<Long, EstadisticaArea> porArea = estadisticaAreaRepository.findAll().stream()
                .collect(Collectors.toMap(EstadisticaArea::getAreaVerdeId, Function.identity()));
        return areaVerdeRepository.findAll().stream()
                .map(area -> EstadisticaAreaResponse.de(area, porArea.get(area.getId())))
                .toList();
    }
}
