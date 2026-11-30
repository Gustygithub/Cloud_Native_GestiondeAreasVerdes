package com.areasverdes.reportes.mensajeria;

import com.areasverdes.reportes.config.RabbitNames;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.util.List;

/**
 * Las dead letter queues que administra y vigila ms-reportes (prefijo {@code mensajeria.dlq} en
 * application.yml): una por cola de trabajo, con el nombre "&lt;cola&gt;.dlq". El valor por defecto es el
 * de RabbitNames; el application.yml lo repite para que sea visible y editable sin recompilar.
 *
 * @param colas nombres de las DLQ; es la lista que usan el monitor, el panel y /api/admin/dlq
 */
@ConfigurationProperties(prefix = "mensajeria.dlq")
public record DlqProperties(
        @DefaultValue({
                RabbitNames.REPORTES_MANTENIMIENTO_DLQ,
                RabbitNames.NOTIFICACIONES_COMPLETADO_DLQ,
                RabbitNames.CUADRILLA_PODA_DLQ,
                RabbitNames.AUDITORIA_REPORTES_DLQ,
                RabbitNames.AREAS_REPORTES_DLQ}) List<String> colas) {

    public DlqProperties {
        colas = List.copyOf(colas);
    }
}
