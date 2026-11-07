package com.areasverdes.areas.messaging.kafka;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

/** Productor de mantenimientos: valida el contrato y encola en el outbox de Kafka (sin broker). */
class MantenimientoKafkaProducerTest {

    private static final ValidatorFactory FACTORY = Validation.buildDefaultValidatorFactory();
    private final Validator validator = FACTORY.getValidator();
    private final ObjectMapper objectMapper = new ObjectMapper().registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    private KafkaOutboxEventoRepository repository;
    private KafkaOutboxRelay relay;

    @BeforeEach
    void setUp() {
        repository = mock(KafkaOutboxEventoRepository.class);
        relay = mock(KafkaOutboxRelay.class);
    }

    @AfterAll
    static void cerrar() {
        FACTORY.close();
    }

    private MantenimientoKafkaProducer productor(boolean habilitado) {
        return new MantenimientoKafkaProducer(repository, relay, objectMapper, validator, habilitado);
    }

    private static MantenimientoKafkaEvent evento(Long mantenimientoId, Long areaId) {
        return new MantenimientoKafkaEvent(UUID.randomUUID().toString(), MantenimientoKafkaEvent.MANTENIMIENTO_PROGRAMADO,
                Instant.now(), 1, KafkaTopics.ORIGEN, mantenimientoId, areaId, "Plaza de Armas",
                LocalDate.of(2026, 12, 15), "Cuadrilla Centro", List.of(1L));
    }

    @Test
    void eventoValidoSeEncolaConKeyAreaYSePideElEnvio() throws Exception {
        MantenimientoKafkaEvent e = evento(7L, 2L);

        productor(true).alPublicarse(e); // sin transacción activa: pide el envío de inmediato

        ArgumentCaptor<KafkaOutboxEvento> captor = ArgumentCaptor.forClass(KafkaOutboxEvento.class);
        verify(repository).save(captor.capture());
        KafkaOutboxEvento fila = captor.getValue();
        assertThat(fila.getTopico()).isEqualTo(KafkaTopics.MANTENIMIENTOS_EVENTOS);
        assertThat(fila.getClave()).isEqualTo("2");
        assertThat(fila.getEventId()).isEqualTo(e.eventId());
        assertThat(objectMapper.readTree(fila.getPayload()).get("fechaProgramada").asText()).isEqualTo("2026-12-15");
        verify(relay).solicitarEnvio();
    }

    @Test
    void eventoSinIdsDelContratoNoSePublica() {
        productor(true).alPublicarse(evento(null, null));

        verify(repository, never()).save(any());
        verify(relay, never()).solicitarEnvio();
    }

    @Test
    void deshabilitadoSoloLogueaYNoEncola() {
        productor(false).alPublicarse(evento(7L, 2L));

        verify(repository, never()).save(any());
        verify(relay, never()).solicitarEnvio();
    }
}
