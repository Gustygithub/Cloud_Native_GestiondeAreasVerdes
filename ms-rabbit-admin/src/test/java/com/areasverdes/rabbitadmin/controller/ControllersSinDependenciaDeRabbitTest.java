package com.areasverdes.rabbitadmin.controller;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regla de diseño: toda la lógica de RabbitMQ vive en RabbitAdminService. Los controllers (y el
 * handler de errores) no importan Spring AMQP ni el cliente de RabbitMQ, solo llaman al servicio.
 */
class ControllersSinDependenciaDeRabbitTest {

    @Test
    void ningunControllerImportaSpringAmqpNiComRabbitmq() throws IOException {
        Path carpeta = Path.of("src/main/java/com/areasverdes/rabbitadmin/controller");
        List<Path> fuentes;
        try (Stream<Path> archivos = Files.list(carpeta)) {
            fuentes = archivos.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertThat(fuentes).as("controllers encontrados").hasSizeGreaterThanOrEqualTo(5);

        for (Path fuente : fuentes) {
            assertThat(Files.readAllLines(fuente))
                    .as(fuente.getFileName().toString())
                    .noneMatch(linea -> linea.startsWith("import org.springframework.amqp")
                            || linea.startsWith("import com.rabbitmq"));
        }
    }
}
