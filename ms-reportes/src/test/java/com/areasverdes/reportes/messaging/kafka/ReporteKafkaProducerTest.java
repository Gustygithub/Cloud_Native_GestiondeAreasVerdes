package com.areasverdes.reportes.messaging.kafka;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.core.KafkaTemplate;

import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** El productor de Kafka nunca propaga fallos a la petición HTTP (ni síncronos ni asíncronos). */
@ExtendWith(MockitoExtension.class)
class ReporteKafkaProducerTest {

    private static jakarta.validation.ValidatorFactory factory;
    private static Validator validator;

    @Mock
    private KafkaTemplate<String, ReporteKafkaEvent> kafkaTemplate;

    @BeforeAll
    static void crearValidador() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void cerrarValidador() {
        factory.close();
    }

    private static ReporteKafkaEvent evento() {
        return new ReporteKafkaEvent("8f1c2b1e-0000-4000-8000-000000000001", ReporteKafkaEvent.TIPO_CREADO,
                Instant.now(), 1, "ms-reportes", 10L, 3L, "Plaza", "PODA", null, "PENDIENTE");
    }

    @Test
    void publicaConKeyAreaVerdeIdEnElTopicoDeReportes() {
        when(kafkaTemplate.send(anyString(), anyString(), any())).thenReturn(new CompletableFuture<>());

        new ReporteKafkaProducer(kafkaTemplate, validator, true).publicar(evento());

        verify(kafkaTemplate).send(eq(KafkaTopics.REPORTES_EVENTOS), eq("3"), any(ReporteKafkaEvent.class));
    }

    @Test
    void unFalloAsincronoDelEnvioNoSePropaga() {
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("broker caído")));

        assertThatCode(() -> new ReporteKafkaProducer(kafkaTemplate, validator, true).publicar(evento()))
                .doesNotThrowAnyException();
    }

    @Test
    void unFalloSincronoDelEnvioNoSePropaga() {
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenThrow(new KafkaException("Timeout esperando metadata (max.block.ms)"));

        assertThatCode(() -> new ReporteKafkaProducer(kafkaTemplate, validator, true).publicar(evento()))
                .doesNotThrowAnyException();
    }

    @Test
    void unEventoInvalidoNoSeEnvia() {
        ReporteKafkaEvent invalido = new ReporteKafkaEvent("", null, null, 1, "ms-reportes", null, null,
                null, null, null, "");

        assertThatCode(() -> new ReporteKafkaProducer(kafkaTemplate, validator, true).publicar(invalido))
                .doesNotThrowAnyException();
        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
    }

    @Test
    void conKafkaDeshabilitadoNoSeEnviaNada() {
        new ReporteKafkaProducer(kafkaTemplate, validator, false).publicar(evento());

        verify(kafkaTemplate, never()).send(anyString(), anyString(), any());
    }

    @Test
    void trasUnFalloSincronoSeAbreElCircuitoYSeOmitenLosEnviosHastaQuePasaLaPausa() {
        AtomicLong reloj = new AtomicLong(TimeUnit.SECONDS.toNanos(100));
        ReporteKafkaProducer producer = new ReporteKafkaProducer(kafkaTemplate, validator, true, 10_000, reloj::get);
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenThrow(new KafkaException("Timeout esperando metadata (max.block.ms)"));

        producer.publicar(evento());          // falla: abre el circuito
        producer.publicar(evento());          // dentro de la pausa: no llega a send()
        producer.publicar(evento());
        verify(kafkaTemplate, times(1)).send(anyString(), anyString(), any());
        assertThat(producer.fallidos()).isEqualTo(1);
        assertThat(producer.descartados()).isEqualTo(2);

        reloj.addAndGet(TimeUnit.SECONDS.toNanos(11)); // pasó la pausa: se vuelve a intentar
        producer.publicar(evento());
        verify(kafkaTemplate, times(2)).send(anyString(), anyString(), any());
    }

    @Test
    void cuentaLosEnviosExitososYLosFallosAsincronos() {
        ReporteKafkaProducer producer = new ReporteKafkaProducer(kafkaTemplate, validator, true);
        when(kafkaTemplate.send(anyString(), anyString(), any()))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("broker caído")));

        producer.publicar(evento());

        assertThat(producer.fallidos()).isEqualTo(1);
        assertThat(producer.enviados()).isZero();
        // Un fallo asíncrono (tras los reintentos del cliente) no abre el circuito: el siguiente se intenta.
        producer.publicar(evento());
        verify(kafkaTemplate, times(2)).send(anyString(), anyString(), any());
    }
}
