package com.areasverdes.kafkaadmin.service;

import com.areasverdes.kafkaadmin.config.KafkaAdminProperties;
import com.areasverdes.kafkaadmin.config.KafkaAdminProperties.EspecificacionTopico;
import com.areasverdes.kafkaadmin.dto.AsignacionResponse;
import com.areasverdes.kafkaadmin.dto.BrokerResponse;
import com.areasverdes.kafkaadmin.dto.ClusterResponse;
import com.areasverdes.kafkaadmin.dto.ConfigResponse;
import com.areasverdes.kafkaadmin.dto.ConfigsActualizadasResponse;
import com.areasverdes.kafkaadmin.dto.ConsumerGroupDetalleResponse;
import com.areasverdes.kafkaadmin.dto.ConsumerGroupResumenResponse;
import com.areasverdes.kafkaadmin.dto.DiferenciaContratoResponse;
import com.areasverdes.kafkaadmin.dto.MiembroResponse;
import com.areasverdes.kafkaadmin.dto.OffsetParticionResponse;
import com.areasverdes.kafkaadmin.dto.OffsetReseteadoResponse;
import com.areasverdes.kafkaadmin.dto.ParticionResponse;
import com.areasverdes.kafkaadmin.dto.ParticionesResponse;
import com.areasverdes.kafkaadmin.dto.ResetOffsetsRequest;
import com.areasverdes.kafkaadmin.dto.ResetOffsetsResponse;
import com.areasverdes.kafkaadmin.dto.TopicCreadoResponse;
import com.areasverdes.kafkaadmin.dto.TopicDetalleResponse;
import com.areasverdes.kafkaadmin.dto.TopicRequest;
import com.areasverdes.kafkaadmin.dto.TopicResumenResponse;
import com.areasverdes.kafkaadmin.dto.VerificacionPlataformaResponse;
import com.areasverdes.kafkaadmin.dto.VerificacionTopicoResponse;
import com.areasverdes.kafkaadmin.exception.BrokerNoDisponibleException;
import com.areasverdes.kafkaadmin.exception.ConflictoKafkaException;
import com.areasverdes.kafkaadmin.exception.RecursoNoEncontradoException;
import com.areasverdes.kafkaadmin.exception.RecursoProtegidoException;
import com.areasverdes.kafkaadmin.exception.SolicitudInvalidaException;
import org.apache.kafka.clients.admin.AdminClient;
import org.apache.kafka.clients.admin.AlterConfigOp;
import org.apache.kafka.clients.admin.Config;
import org.apache.kafka.clients.admin.ConfigEntry;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.ConsumerGroupListing;
import org.apache.kafka.clients.admin.DescribeClusterResult;
import org.apache.kafka.clients.admin.ListConsumerGroupOffsetsSpec;
import org.apache.kafka.clients.admin.ListOffsetsResult;
import org.apache.kafka.clients.admin.ListTopicsOptions;
import org.apache.kafka.clients.admin.MemberDescription;
import org.apache.kafka.clients.admin.NewPartitions;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.admin.TopicListing;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.ConsumerGroupState;
import org.apache.kafka.common.KafkaFuture;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.TopicPartitionInfo;
import org.apache.kafka.common.config.ConfigResource;
import org.apache.kafka.common.errors.FencedInstanceIdException;
import org.apache.kafka.common.errors.GroupIdNotFoundException;
import org.apache.kafka.common.errors.GroupNotEmptyException;
import org.apache.kafka.common.errors.InvalidConfigurationException;
import org.apache.kafka.common.errors.InvalidPartitionsException;
import org.apache.kafka.common.errors.InvalidReplicationFactorException;
import org.apache.kafka.common.errors.InvalidRequestException;
import org.apache.kafka.common.errors.InvalidTopicException;
import org.apache.kafka.common.errors.PolicyViolationException;
import org.apache.kafka.common.errors.RebalanceInProgressException;
import org.apache.kafka.common.errors.TopicExistsException;
import org.apache.kafka.common.errors.UnknownMemberIdException;
import org.apache.kafka.common.errors.UnknownTopicOrPartitionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Toda la lógica de Kafka del administrador, sobre un {@link AdminClient}. Los controllers solo
 * llaman a esta clase y no conocen el cliente de Kafka: los errores del clúster salen traducidos
 * a excepciones de dominio (404, 409, 400 o 503 en el GlobalExceptionHandler).
 */
@Service
public class KafkaAdminService {

    private static final Logger log = LoggerFactory.getLogger(KafkaAdminService.class);

    /** Tópicos propios de Kafka y de su ecosistema (Schema Registry) que nunca se modifican por la API. */
    private static final Set<String> TOPICOS_INTERNOS = Set.of("__consumer_offsets", "__transaction_state", "_schemas");

    private static final Comparator<TopicPartition> POR_TOPICO_Y_PARTICION =
            Comparator.comparing(TopicPartition::topic).thenComparingInt(TopicPartition::partition);

    private static final String MIN_ISR = "min.insync.replicas";
    private static final String CLEANUP_POLICY = "cleanup.policy";
    private static final String SUFIJO_DLT = ".DLT";

    private final AdminClient admin;
    private final Set<String> protegidos;
    private final Map<String, EspecificacionTopico> plataforma;
    private final long esperaMaximaMs;

    public KafkaAdminService(AdminClient admin, KafkaAdminProperties propiedades) {
        this.admin = admin;
        this.protegidos = propiedades.protegidosComoConjunto();
        this.plataforma = propiedades.plataforma();
        // El AdminClient ya corta en default.api.timeout.ms; el margen evita quedar colgados si no lo hace.
        this.esperaMaximaMs = propiedades.apiTimeoutMs() + 2000L;
    }

    // ---------------------------------------------------------------- clúster

    public ClusterResponse describirCluster() {
        DescribeClusterResult resultado = admin.describeCluster();
        String clusterId = esperar(resultado.clusterId(), "El clúster");
        Node controlador = esperar(resultado.controller(), "El clúster");
        List<BrokerResponse> brokers = esperar(resultado.nodes(), "El clúster").stream()
                .map(KafkaAdminService::broker)
                .sorted(Comparator.comparingInt(BrokerResponse::id))
                .toList();
        BrokerResponse controller = controlador == null || controlador.isEmpty() ? null : broker(controlador);
        return new ClusterResponse(clusterId, controller, brokers.size(), brokers);
    }

    // ---------------------------------------------------------------- tópicos

    public List<TopicResumenResponse> listarTopicos(boolean incluirInternos) {
        Collection<TopicListing> listados = esperar(
                admin.listTopics(new ListTopicsOptions().listInternal(true)).listings(), "Los tópicos");
        List<String> nombres = listados.stream()
                .filter(t -> incluirInternos || !(t.isInternal() || esInterno(t.name())))
                .map(TopicListing::name)
                .sorted()
                .toList();
        if (nombres.isEmpty()) {
            return List.of();
        }

        Map<String, KafkaFuture<TopicDescription>> descripciones = admin.describeTopics(nombres).topicNameValues();
        List<TopicResumenResponse> respuesta = new ArrayList<>();
        for (String nombre : nombres) {
            try {
                TopicDescription d = esperar(descripciones.get(nombre), "El tópico '" + nombre + "'");
                respuesta.add(new TopicResumenResponse(nombre, d.partitions().size(), factorReplicacion(d),
                        d.isInternal() || esInterno(nombre), esProtegido(nombre)));
            } catch (RecursoNoEncontradoException e) {
                // Se borró entre el listado y la descripción: simplemente no se muestra.
                log.debug("[KAFKA-ADMIN] El tópico '{}' desapareció mientras se listaba", nombre);
            }
        }
        return respuesta;
    }

    public TopicDetalleResponse obtenerTopico(String nombre) {
        TopicDescription descripcion = describirTopico(nombre);
        List<TopicPartition> particiones = particionesDe(descripcion);
        Map<TopicPartition, Long> inicio = offsets(particiones, OffsetSpec.earliest(), true);
        Map<TopicPartition, Long> fin = offsets(particiones, OffsetSpec.latest(), true);

        List<ParticionResponse> detalle = descripcion.partitions().stream()
                .sorted(Comparator.comparingInt(TopicPartitionInfo::partition))
                .map(p -> {
                    TopicPartition tp = new TopicPartition(nombre, p.partition());
                    long desde = inicio.getOrDefault(tp, -1L);
                    long hasta = fin.getOrDefault(tp, -1L);
                    Integer lider = p.leader() == null || p.leader().isEmpty() ? null : p.leader().id();
                    return new ParticionResponse(p.partition(), lider, ids(p.replicas()), ids(p.isr()),
                            desde, hasta, desde >= 0 && hasta >= desde ? hasta - desde : 0);
                })
                .toList();
        long totales = detalle.stream().mapToLong(ParticionResponse::mensajes).sum();

        ConfigResource recurso = new ConfigResource(ConfigResource.Type.TOPIC, nombre);
        Config config = esperar(admin.describeConfigs(List.of(recurso)).values().get(recurso), "El tópico '" + nombre + "'");
        List<ConfigResponse> configs = config.entries().stream()
                .filter(e -> e.source() != ConfigEntry.ConfigSource.DEFAULT_CONFIG
                        || ReglasConfigTopico.CLAVES_MOSTRADAS.contains(e.name()))
                .sorted(Comparator.comparing(ConfigEntry::name))
                .map(e -> new ConfigResponse(e.name(), e.isSensitive() ? null : e.value(), e.source().name(),
                        e.isDefault(), e.isSensitive()))
                .toList();

        String topicId = descripcion.topicId() == null ? null : descripcion.topicId().toString();
        return new TopicDetalleResponse(nombre, topicId, descripcion.isInternal() || esInterno(nombre), esProtegido(nombre),
                descripcion.partitions().size(), factorReplicacion(descripcion), totales, detalle, configs);
    }

    public TopicCreadoResponse crearTopico(TopicRequest solicitud) {
        String nombre = solicitud.nombre();
        rechazarSiInterno(nombre, "crear");
        Map<String, String> configs = ReglasConfigTopico.validar(solicitud.configsEfectivas(), false);

        int factor = solicitud.factorReplicacion();
        int brokers = cantidadBrokers();
        if (factor > brokers) {
            throw new SolicitudInvalidaException("factorReplicacion: " + factor + " supera la cantidad de brokers del clúster ("
                    + brokers + ")");
        }
        validarMinIsr(configs, factor);
        if (!configs.containsKey(MIN_ISR)) {
            // Sin min.insync.replicas explícito el tópico hereda el del broker (2 en el clúster del contrato).
            int porDefecto = minIsrPorDefectoDelBroker();
            if (porDefecto > factor) {
                throw new SolicitudInvalidaException("min.insync.replicas: el valor por defecto del broker (" + porDefecto
                        + ") supera el factor de replicación (" + factor + "); con acks=all ningún productor podría escribir. "
                        + "Indique en configs un min.insync.replicas <= " + factor + " o aumente factorReplicacion");
            }
        }

        NewTopic nuevo = new NewTopic(nombre, solicitud.particiones(), (short) factor).configs(configs);
        esperar(admin.createTopics(List.of(nuevo)).all(), "El tópico '" + nombre + "'");
        return new TopicCreadoResponse(nombre, solicitud.particiones(), factor, configs);
    }

    /** Valor no nulo → SET; valor null → DELETE (la clave vuelve al valor por defecto del broker). */
    public ConfigsActualizadasResponse actualizarConfigs(String nombre, Map<String, String> cambios) {
        rechazarSiInterno(nombre, "modificar la configuración de");
        if (cambios == null || cambios.isEmpty()) {
            throw new SolicitudInvalidaException("Debe indicar al menos una configuración (clave → valor, o null para restablecer)");
        }
        Map<String, String> normalizadas = ReglasConfigTopico.validar(cambios, true);
        if (protegidos.contains(nombre)) {
            protegerContrato(nombre, normalizadas);
        }
        TopicDescription descripcion = describirTopico(nombre);
        int factor = factorReplicacion(descripcion);
        validarMinIsr(normalizadas, factor);
        if (normalizadas.containsKey(MIN_ISR) && normalizadas.get(MIN_ISR) == null) {
            // DELETE: el tópico vuelve al min.insync.replicas del broker, que también debe caber en su RF.
            int porDefecto = minIsrPorDefectoDelBroker();
            if (porDefecto > factor) {
                throw new SolicitudInvalidaException("min.insync.replicas: al restablecerlo quedaría en el valor por defecto "
                        + "del broker (" + porDefecto + "), que supera el factor de replicación (" + factor
                        + "); con acks=all ningún productor podría escribir");
            }
        }

        Map<String, String> aplicadas = new LinkedHashMap<>();
        List<String> restablecidas = new ArrayList<>();
        List<AlterConfigOp> operaciones = new ArrayList<>();
        normalizadas.forEach((clave, valor) -> {
            if (valor == null) {
                operaciones.add(new AlterConfigOp(new ConfigEntry(clave, null), AlterConfigOp.OpType.DELETE));
                restablecidas.add(clave);
            } else {
                operaciones.add(new AlterConfigOp(new ConfigEntry(clave, valor), AlterConfigOp.OpType.SET));
                aplicadas.put(clave, valor);
            }
        });

        ConfigResource recurso = new ConfigResource(ConfigResource.Type.TOPIC, nombre);
        esperar(admin.incrementalAlterConfigs(Map.of(recurso, operaciones)).all(), "El tópico '" + nombre + "'");
        return new ConfigsActualizadasResponse(nombre, aplicadas, restablecidas);
    }

    /**
     * Amplía las particiones. Los tópicos de la plataforma no se tocan: su key (areaVerdeId) fija la
     * partición y el orden por área, y cada DLT debe tener las mismas particiones que su origen para
     * que DeadLetterPublishingRecoverer publique en la misma partición. En los demás tópicos, si existe
     * la DLT hermana ({@code <nombre>.DLT}) se amplía en la misma llamada al mismo total.
     */
    public ParticionesResponse ampliarParticiones(String nombre, int total) {
        rechazarSiInterno(nombre, "cambiar las particiones de");
        String dlt = nombre + SUFIJO_DLT;
        if (protegidos.contains(nombre) || protegidos.contains(dlt)) {
            throw new RecursoProtegidoException("'" + nombre + "' es parte de la plataforma de streaming "
                    + "(kafka-admin.protegidos): no se pueden cambiar sus particiones por esta API. La key (areaVerdeId) "
                    + "fija la partición y el orden por área, y su DLT debe conservar las mismas particiones que el origen; "
                    + "el cambio se hace en el contrato de tópicos y se despliega en todos los servicios");
        }
        int actuales = describirTopico(nombre).partitions().size();
        if (total <= actuales) {
            throw new SolicitudInvalidaException("total: debe ser mayor que las particiones actuales (" + actuales
                    + "); Kafka no permite reducir particiones");
        }

        Map<String, NewPartitions> pedido = new LinkedHashMap<>();
        pedido.put(nombre, NewPartitions.increaseTo(total));
        String dltAmpliada = null;
        if (!nombre.endsWith(SUFIJO_DLT)) {
            Integer particionesDlt = particionesSiExiste(dlt);
            if (particionesDlt != null && particionesDlt < total) {
                pedido.put(dlt, NewPartitions.increaseTo(total));
                dltAmpliada = dlt;
            }
        }
        esperar(admin.createPartitions(pedido).all(), "El tópico '" + nombre + "'");
        return new ParticionesResponse(nombre, actuales, total, dltAmpliada);
    }

    public void eliminarTopico(String nombre) {
        rechazarSiProtegido(nombre, "eliminar");
        esperar(admin.deleteTopics(List.of(nombre)).all(), "El tópico '" + nombre + "'");
    }

    // ------------------------------------------------- verificación del contrato

    /**
     * Compara cada tópico de {@code kafka-admin.plataforma} con lo que exige el contrato: existencia,
     * particiones, factor de replicación, configs (cleanup.policy, retention.ms, min.insync.replicas...)
     * y que cada DLT tenga las mismas particiones que su tópico origen.
     */
    public VerificacionPlataformaResponse verificarPlataforma() {
        if (plataforma.isEmpty()) {
            return new VerificacionPlataformaResponse(true, List.of());
        }
        List<String> nombres = List.copyOf(plataforma.keySet());
        Map<String, KafkaFuture<TopicDescription>> futuros = admin.describeTopics(nombres).topicNameValues();
        Map<String, TopicDescription> existentes = new HashMap<>();
        for (String nombre : nombres) {
            try {
                existentes.put(nombre, esperar(futuros.get(nombre), "El tópico '" + nombre + "'"));
            } catch (RecursoNoEncontradoException e) {
                // No existe: se informa como diferencia.
            }
        }
        Map<ConfigResource, Config> configs = existentes.isEmpty() ? Map.of() : esperar(admin.describeConfigs(
                existentes.keySet().stream().map(n -> new ConfigResource(ConfigResource.Type.TOPIC, n)).toList()).all(),
                "Las configuraciones de los tópicos de la plataforma");

        List<VerificacionTopicoResponse> topicos = new ArrayList<>();
        plataforma.forEach((nombre, especificacion) -> {
            TopicDescription descripcion = existentes.get(nombre);
            if (descripcion == null) {
                topicos.add(new VerificacionTopicoResponse(nombre, false, false,
                        List.of(new DiferenciaContratoResponse("existe", "sí", "no"))));
                return;
            }
            List<DiferenciaContratoResponse> diferencias = new ArrayList<>();
            int particiones = descripcion.partitions().size();
            if (especificacion.particiones() != null && especificacion.particiones() != particiones) {
                diferencias.add(new DiferenciaContratoResponse("particiones", especificacion.particiones().toString(),
                        Integer.toString(particiones)));
            }
            int factor = factorReplicacionMinimo(descripcion);
            if (especificacion.replicas() != null && especificacion.replicas() != factor) {
                diferencias.add(new DiferenciaContratoResponse("factorReplicacion", especificacion.replicas().toString(),
                        Integer.toString(factor)));
            }
            Config config = configs.get(new ConfigResource(ConfigResource.Type.TOPIC, nombre));
            especificacion.configs().forEach((clave, esperado) -> {
                ConfigEntry entrada = config == null ? null : config.get(clave);
                String actual = entrada == null ? null : entrada.value();
                if (!mismoValor(clave, esperado, actual)) {
                    diferencias.add(new DiferenciaContratoResponse(clave, esperado, actual));
                }
            });
            if (nombre.endsWith(SUFIJO_DLT)) {
                String origen = nombre.substring(0, nombre.length() - SUFIJO_DLT.length());
                TopicDescription descripcionOrigen = existentes.get(origen);
                if (descripcionOrigen != null && descripcionOrigen.partitions().size() != particiones) {
                    diferencias.add(new DiferenciaContratoResponse("particiones (iguales al origen '" + origen + "')",
                            Integer.toString(descripcionOrigen.partitions().size()), Integer.toString(particiones)));
                }
            }
            topicos.add(new VerificacionTopicoResponse(nombre, true, diferencias.isEmpty(), List.copyOf(diferencias)));
        });
        boolean cumple = topicos.stream().allMatch(VerificacionTopicoResponse::cumple);
        if (!cumple) {
            log.warn("[KAFKA-ADMIN] Tópicos de la plataforma fuera de contrato: {}", topicos.stream()
                    .filter(t -> !t.cumple()).map(VerificacionTopicoResponse::nombre).toList());
        }
        return new VerificacionPlataformaResponse(cumple, List.copyOf(topicos));
    }

    // -------------------------------------------------------- consumer groups

    public List<ConsumerGroupResumenResponse> listarConsumerGroups() {
        Collection<ConsumerGroupListing> listados = esperar(admin.listConsumerGroups().all(), "Los consumer groups");
        List<String> ids = listados.stream().map(ConsumerGroupListing::groupId).sorted().toList();
        if (ids.isEmpty()) {
            return List.of();
        }

        Map<String, ConsumerGroupDescription> descripciones = esperar(admin.describeConsumerGroups(ids).all(), "Los consumer groups");
        Map<String, ListConsumerGroupOffsetsSpec> specs = ids.stream()
                .collect(Collectors.toMap(Function.identity(), id -> new ListConsumerGroupOffsetsSpec()));
        Map<String, Map<TopicPartition, OffsetAndMetadata>> comprometidos =
                esperar(admin.listConsumerGroupOffsets(specs).all(), "Los offsets de los consumer groups");

        Set<TopicPartition> todas = new HashSet<>();
        comprometidos.values().forEach(m -> todas.addAll(m.keySet()));
        Map<TopicPartition, Long> fin = offsets(todas, OffsetSpec.latest(), true);

        return ids.stream().map(id -> {
            ConsumerGroupDescription d = descripciones.get(id);
            Map<TopicPartition, OffsetAndMetadata> offsetsGrupo = comprometidos.getOrDefault(id, Map.of());
            long lag = offsetsGrupo.entrySet().stream()
                    .filter(e -> e.getValue() != null)
                    .mapToLong(e -> lag(e.getValue().offset(), fin.getOrDefault(e.getKey(), -1L)))
                    .sum();
            String estado = d == null ? ConsumerGroupState.UNKNOWN.name() : d.state().name();
            int miembros = d == null ? 0 : d.members().size();
            return new ConsumerGroupResumenResponse(id, estado, miembros, lag);
        }).toList();
    }

    public ConsumerGroupDetalleResponse obtenerConsumerGroup(String groupId) {
        ConsumerGroupDescription descripcion = describirGrupo(groupId);
        Map<TopicPartition, OffsetAndMetadata> comprometidos = offsetsComprometidos(groupId);
        if (descripcion.state() == ConsumerGroupState.DEAD && descripcion.members().isEmpty() && comprometidos.isEmpty()) {
            throw new RecursoNoEncontradoException("El consumer group '" + groupId + "' no existe");
        }

        List<MiembroResponse> miembros = descripcion.members().stream()
                .sorted(Comparator.comparing(MemberDescription::consumerId))
                .map(m -> new MiembroResponse(m.consumerId(), m.clientId(), m.host(),
                        m.assignment().topicPartitions().stream()
                                .sorted(POR_TOPICO_Y_PARTICION)
                                .map(tp -> new AsignacionResponse(tp.topic(), tp.partition()))
                                .toList()))
                .toList();

        Map<TopicPartition, Long> fin = offsets(comprometidos.keySet(), OffsetSpec.latest(), true);
        List<OffsetParticionResponse> offsets = comprometidos.entrySet().stream()
                .sorted(Map.Entry.comparingByKey(POR_TOPICO_Y_PARTICION))
                .map(e -> {
                    long comprometido = e.getValue().offset();
                    long logEnd = fin.getOrDefault(e.getKey(), -1L);
                    return new OffsetParticionResponse(e.getKey().topic(), e.getKey().partition(), comprometido, logEnd,
                            lag(comprometido, logEnd));
                })
                .toList();
        long lagTotal = offsets.stream().mapToLong(OffsetParticionResponse::lag).sum();

        Node coordinador = descripcion.coordinator();
        String textoCoordinador = coordinador == null || coordinador.isEmpty() ? null
                : coordinador.id() + "@" + coordinador.host() + ":" + coordinador.port();
        return new ConsumerGroupDetalleResponse(groupId, descripcion.state().name(), textoCoordinador,
                descripcion.partitionAssignor(), miembros, offsets, lagTotal);
    }

    /**
     * Reposiciona los offsets del grupo en todas las particiones del tópico. Solo con el grupo vacío
     * (EMPTY o DEAD): con consumidores activos el coordinador rechazaría el commit y, peor, los
     * consumidores sobrescribirían los offsets nuevos con su propio progreso.
     */
    public ResetOffsetsResponse resetearOffsets(String groupId, ResetOffsetsRequest solicitud) {
        String topico = solicitud.topico();
        rechazarSiInterno(topico, "reposicionar offsets en");
        ConsumerGroupDescription grupo = describirGrupo(groupId);
        exigirGrupoVacio(grupo, "reposicionar sus offsets");
        Map<TopicPartition, OffsetAndMetadata> anteriores = offsetsComprometidos(groupId);
        if (grupo.state() == ConsumerGroupState.DEAD && grupo.members().isEmpty() && anteriores.isEmpty()
                && !solicitud.permiteCrearGrupo()) {
            // Igual que obtenerConsumerGroup: un groupId mal escrito no debe crear un grupo fantasma.
            throw new RecursoNoEncontradoException("El consumer group '" + groupId + "' no existe (para posicionar "
                    + "un grupo nuevo envíe \"crearSiNoExiste\": true)");
        }

        List<TopicPartition> particiones = particionesDe(describirTopico(topico));
        Map<TopicPartition, Long> inicio = offsets(particiones, OffsetSpec.earliest(), false);
        Map<TopicPartition, Long> fin = offsets(particiones, OffsetSpec.latest(), false);

        Map<TopicPartition, Long> nuevos = switch (solicitud.estrategia()) {
            case EARLIEST -> inicio;
            case LATEST -> fin;
            case OFFSET -> {
                long objetivo = offsetPedido(solicitud.valor());
                // Fuera del rango retenido el consumidor caería en auto.offset.reset: se acota al rango válido.
                yield particiones.stream().collect(Collectors.toMap(Function.identity(),
                        tp -> Math.max(inicio.get(tp), Math.min(objetivo, fin.get(tp)))));
            }
            case TIMESTAMP -> {
                long instante = instantePedido(solicitud.valor());
                Map<TopicPartition, Long> porInstante = offsets(particiones, OffsetSpec.forTimestamp(instante), false);
                // -1: no hay mensajes desde ese instante en la partición → queda al final.
                yield particiones.stream().collect(Collectors.toMap(Function.identity(),
                        tp -> porInstante.getOrDefault(tp, -1L) < 0 ? fin.get(tp) : porInstante.get(tp)));
            }
        };

        Map<TopicPartition, OffsetAndMetadata> aComprometer = new HashMap<>();
        nuevos.forEach((tp, offset) -> aComprometer.put(tp, new OffsetAndMetadata(offset)));
        esperar(admin.alterConsumerGroupOffsets(groupId, aComprometer).all(), "El consumer group '" + groupId + "'");

        List<OffsetReseteadoResponse> detalle = particiones.stream()
                .sorted(POR_TOPICO_Y_PARTICION)
                .map(tp -> new OffsetReseteadoResponse(tp.partition(),
                        anteriores.get(tp) == null ? null : anteriores.get(tp).offset(), nuevos.get(tp)))
                .toList();
        return new ResetOffsetsResponse(groupId, topico, solicitud.estrategia(), detalle);
    }

    public void eliminarConsumerGroup(String groupId) {
        exigirGrupoVacio(describirGrupo(groupId), "eliminarlo");
        esperar(admin.deleteConsumerGroups(List.of(groupId)).all(), "El consumer group '" + groupId + "'");
    }

    // ---------------------------------------------------------------- reglas

    public boolean esInterno(String nombre) {
        return nombre.startsWith("__") || TOPICOS_INTERNOS.contains(nombre);
    }

    public boolean esProtegido(String nombre) {
        return esInterno(nombre) || protegidos.contains(nombre);
    }

    private void rechazarSiInterno(String nombre, String accion) {
        if (esInterno(nombre)) {
            throw new RecursoProtegidoException("'" + nombre + "' es un tópico interno de Kafka: no se puede " + accion
                    + " por esta API");
        }
    }

    private void rechazarSiProtegido(String nombre, String accion) {
        rechazarSiInterno(nombre, accion);
        if (protegidos.contains(nombre)) {
            throw new RecursoProtegidoException("'" + nombre + "' es parte de la plataforma de streaming "
                    + "(kafka-admin.protegidos): no se puede " + accion);
        }
    }

    /**
     * En los tópicos de la plataforma el contrato fija la política de limpieza (delete para eventos y
     * DLT, compact para el snapshot por área) y el mínimo de réplicas sincronizadas: no se cambian por
     * la API. Sí se pueden ajustar retention.ms, segment.ms y otras configs no destructivas.
     */
    private void protegerContrato(String nombre, Map<String, String> cambios) {
        if (cambios.containsKey(CLEANUP_POLICY)) {
            throw new RecursoProtegidoException("'" + nombre + "' es parte de la plataforma de streaming: su cleanup.policy "
                    + "la fija el contrato (delete en eventos y DLT, compact en el snapshot por área) y no se puede "
                    + "cambiar por esta API");
        }
        EspecificacionTopico especificacion = plataforma.get(nombre);
        Integer minimo = especificacion == null ? null : especificacion.minIsr();
        if (minimo != null && cambios.containsKey(MIN_ISR)) {
            String nuevo = cambios.get(MIN_ISR);
            if (nuevo == null || Integer.parseInt(nuevo) < minimo) {
                throw new RecursoProtegidoException("'" + nombre + "' es parte de la plataforma de streaming: "
                        + "min.insync.replicas no puede quedar por debajo de " + minimo + " (contrato) "
                        + (nuevo == null ? "ni volver al valor por defecto del broker" : "(se pidió " + nuevo + ")"));
            }
        }
    }

    private static void exigirGrupoVacio(ConsumerGroupDescription grupo, String accion) {
        ConsumerGroupState estado = grupo.state();
        if (estado != ConsumerGroupState.EMPTY && estado != ConsumerGroupState.DEAD) {
            throw new ConflictoKafkaException("El consumer group '" + grupo.groupId() + "' está " + estado.name()
                    + " con " + grupo.members().size() + " miembro(s) activo(s): detenga sus consumidores antes de " + accion);
        }
    }

    private static void validarMinIsr(Map<String, String> configs, int factorReplicacion) {
        String minIsr = configs.get("min.insync.replicas");
        if (minIsr != null && Integer.parseInt(minIsr) > factorReplicacion) {
            throw new SolicitudInvalidaException("min.insync.replicas: " + minIsr + " supera el factor de replicación ("
                    + factorReplicacion + "); con acks=all ningún productor podría escribir");
        }
    }

    private static long offsetPedido(String valor) {
        if (!StringUtils.hasText(valor)) {
            throw new SolicitudInvalidaException("valor: es obligatorio con la estrategia OFFSET (número >= 0)");
        }
        try {
            long offset = Long.parseLong(valor.trim());
            if (offset < 0) {
                throw new SolicitudInvalidaException("valor: el offset debe ser >= 0");
            }
            return offset;
        } catch (NumberFormatException e) {
            throw new SolicitudInvalidaException("valor: '" + valor + "' no es un offset numérico");
        }
    }

    private static long instantePedido(String valor) {
        if (!StringUtils.hasText(valor)) {
            throw new SolicitudInvalidaException("valor: es obligatorio con la estrategia TIMESTAMP "
                    + "(epoch en milisegundos o fecha ISO-8601)");
        }
        String texto = valor.trim();
        try {
            long epoch = Long.parseLong(texto);
            if (epoch < 0) {
                throw new SolicitudInvalidaException("valor: el timestamp debe ser >= 0");
            }
            return epoch;
        } catch (NumberFormatException noEsNumero) {
            try {
                return Instant.parse(texto).toEpochMilli();
            } catch (DateTimeParseException e) {
                throw new SolicitudInvalidaException("valor: '" + valor + "' no es un epoch en milisegundos ni una fecha "
                        + "ISO-8601 (p. ej. 2026-11-07T10:00:00Z)");
            }
        }
    }

    // ------------------------------------------------------------ lecturas

    private TopicDescription describirTopico(String nombre) {
        return esperar(admin.describeTopics(List.of(nombre)).topicNameValues().get(nombre), "El tópico '" + nombre + "'");
    }

    private ConsumerGroupDescription describirGrupo(String groupId) {
        return esperar(admin.describeConsumerGroups(List.of(groupId)).describedGroups().get(groupId),
                "El consumer group '" + groupId + "'");
    }

    private Map<TopicPartition, OffsetAndMetadata> offsetsComprometidos(String groupId) {
        Map<TopicPartition, OffsetAndMetadata> offsets = esperar(
                admin.listConsumerGroupOffsets(groupId).partitionsToOffsetAndMetadata(), "El consumer group '" + groupId + "'");
        Map<TopicPartition, OffsetAndMetadata> sinNulos = new HashMap<>();
        offsets.forEach((tp, om) -> {
            if (om != null) {
                sinNulos.put(tp, om);
            }
        });
        return sinNulos;
    }

    private Integer particionesSiExiste(String nombre) {
        try {
            return describirTopico(nombre).partitions().size();
        } catch (RecursoNoEncontradoException e) {
            return null;
        }
    }

    /** min.insync.replicas efectivo del broker: el que hereda un tópico que no lo fija explícitamente. */
    private int minIsrPorDefectoDelBroker() {
        Node nodo = esperar(admin.describeCluster().nodes(), "El clúster").stream()
                .min(Comparator.comparingInt(Node::id))
                .orElseThrow(() -> new BrokerNoDisponibleException("El clúster Kafka no tiene brokers disponibles", null));
        ConfigResource recurso = new ConfigResource(ConfigResource.Type.BROKER, Integer.toString(nodo.id()));
        Config config = esperar(admin.describeConfigs(List.of(recurso)).values().get(recurso), "El broker " + nodo.id());
        ConfigEntry entrada = config.get(MIN_ISR);
        if (entrada == null || !StringUtils.hasText(entrada.value())) {
            return 1;
        }
        return Integer.parseInt(entrada.value().trim());
    }

    private int cantidadBrokers() {
        return esperar(admin.describeCluster().nodes(), "El clúster").size();
    }

    /**
     * Offsets por partición. Tolerante: una partición sin líder queda en -1 en vez de tumbar toda la
     * consulta (útil para ver el detalle de un tópico degradado); estricto: el error se traduce.
     */
    private Map<TopicPartition, Long> offsets(Collection<TopicPartition> particiones, OffsetSpec spec, boolean tolerante) {
        if (particiones.isEmpty()) {
            return Map.of();
        }
        Map<TopicPartition, OffsetSpec> pedido = particiones.stream()
                .collect(Collectors.toMap(Function.identity(), tp -> spec, (a, b) -> a));
        ListOffsetsResult resultado = admin.listOffsets(pedido);
        Map<TopicPartition, Long> offsets = new HashMap<>();
        for (TopicPartition tp : pedido.keySet()) {
            try {
                offsets.put(tp, esperar(resultado.partitionResult(tp), "La partición " + tp).offset());
            } catch (RuntimeException e) {
                if (!tolerante) {
                    throw e;
                }
                log.warn("[KAFKA-ADMIN] No se pudo leer el offset de {}: {}", tp, e.getMessage());
                offsets.put(tp, -1L);
            }
        }
        return offsets;
    }

    // --------------------------------------------- espera y traducción de errores

    private <T> T esperar(KafkaFuture<T> futuro, String recurso) {
        try {
            return futuro.get(esperaMaximaMs, TimeUnit.MILLISECONDS);
        } catch (ExecutionException e) {
            throw traducir(e.getCause() == null ? e : e.getCause(), recurso);
        } catch (TimeoutException e) {
            throw new BrokerNoDisponibleException("El clúster Kafka no respondió en " + esperaMaximaMs + " ms", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BrokerNoDisponibleException("Se interrumpió la espera de la respuesta del clúster Kafka", e);
        }
    }

    private static RuntimeException traducir(Throwable causa, String recurso) {
        if (causa instanceof TopicExistsException) {
            return new ConflictoKafkaException(recurso + " ya existe");
        }
        if (causa instanceof UnknownTopicOrPartitionException || causa instanceof GroupIdNotFoundException) {
            return new RecursoNoEncontradoException(recurso + " no existe");
        }
        if (causa instanceof GroupNotEmptyException || causa instanceof UnknownMemberIdException
                || causa instanceof RebalanceInProgressException || causa instanceof FencedInstanceIdException) {
            return new ConflictoKafkaException(recurso + " tiene consumidores activos: " + causa.getMessage());
        }
        if (causa instanceof InvalidPartitionsException || causa instanceof InvalidReplicationFactorException
                || causa instanceof InvalidConfigurationException || causa instanceof InvalidTopicException
                || causa instanceof InvalidRequestException || causa instanceof PolicyViolationException) {
            log.warn("[KAFKA-ADMIN] El broker rechazó la operación sobre {}: {}", recurso, causa.getMessage());
            return new SolicitudInvalidaException(recurso + ": " + causa.getMessage());
        }
        if (causa instanceof org.apache.kafka.common.errors.TimeoutException) {
            return new BrokerNoDisponibleException("El clúster Kafka no está disponible (timeout del AdminClient): "
                    + causa.getMessage(), causa);
        }
        return new BrokerNoDisponibleException("El clúster Kafka no pudo completar la operación sobre " + recurso.toLowerCase()
                + ": " + causa.getMessage(), causa);
    }

    // ------------------------------------------------------------ utilidades

    private static BrokerResponse broker(Node nodo) {
        return new BrokerResponse(nodo.id(), nodo.host(), nodo.port(), nodo.rack());
    }

    private static int factorReplicacion(TopicDescription descripcion) {
        return descripcion.partitions().isEmpty() ? 0 : descripcion.partitions().get(0).replicas().size();
    }

    /** El RF real del tópico es el de su partición con menos réplicas. */
    private static int factorReplicacionMinimo(TopicDescription descripcion) {
        return descripcion.partitions().stream().mapToInt(p -> p.replicas().size()).min().orElse(0);
    }

    /** Compara valores de config: cleanup.policy sin importar el orden y los números por su valor. */
    private static boolean mismoValor(String clave, String esperado, String actual) {
        if (actual == null || esperado == null) {
            return Objects.equals(esperado, actual);
        }
        if (CLEANUP_POLICY.equals(clave)) {
            return politica(esperado).equals(politica(actual));
        }
        if (esperado.trim().equals(actual.trim())) {
            return true;
        }
        try {
            return new BigDecimal(esperado.trim()).compareTo(new BigDecimal(actual.trim())) == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private static Set<String> politica(String valor) {
        return Arrays.stream(valor.split(",")).map(String::trim).map(String::toLowerCase)
                .collect(Collectors.toSet());
    }

    private static List<TopicPartition> particionesDe(TopicDescription descripcion) {
        return descripcion.partitions().stream()
                .map(p -> new TopicPartition(descripcion.name(), p.partition()))
                .sorted(POR_TOPICO_Y_PARTICION)
                .toList();
    }

    private static List<Integer> ids(List<Node> nodos) {
        return nodos.stream().map(Node::id).toList();
    }

    private static long lag(long comprometido, long logEnd) {
        return logEnd < 0 || comprometido < 0 ? 0 : Math.max(0, logEnd - comprometido);
    }
}
