package com.areasverdes.kafkaadmin.controller;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Regla de diseño: toda la lógica de Kafka vive en KafkaAdminService. Los controllers (y el handler
 * de errores) no importan el cliente de Kafka ni Spring Kafka, solo llaman al servicio.
 */
class ControllersSinDependenciaDeKafkaTest {

    @Test
    void ningunControllerImportaElClienteDeKafka() throws IOException {
        Path carpeta = Path.of("src/main/java/com/areasverdes/kafkaadmin/controller");
        List<Path> fuentes;
        try (Stream<Path> archivos = Files.list(carpeta)) {
            fuentes = archivos.filter(p -> p.toString().endsWith(".java")).toList();
        }
        assertThat(fuentes).as("controllers encontrados").hasSizeGreaterThanOrEqualTo(5);

        for (Path fuente : fuentes) {
            assertThat(Files.readAllLines(fuente))
                    .as(fuente.getFileName().toString())
                    .noneMatch(linea -> linea.startsWith("import org.apache.kafka")
                            || linea.startsWith("import org.springframework.kafka"));
        }
    }
}
