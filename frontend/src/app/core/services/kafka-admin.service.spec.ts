import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { KafkaAdminService } from './kafka-admin.service';
import { DemoKafkaService, ErrorDemo } from '../demo/demo-kafka.service';
import {
  ClusterInfo, ConsumerGroupDetalle, ParticionesActualizadas, ResultadoResetOffsets, TopicoDetalle, VerificacionPlataforma
} from '../models/kafka.model';
import { mensajeErrorBackend } from './mensaje-error';

const BASE = 'http://localhost:8085/api/kafka';

/*
 * Fixtures escritos a partir de los records de ms-kafka-admin/.../dto (mismos nombres de campo).
 * Si un record cambia, estos objetos dejan de compilar contra el modelo o los expect fallan.
 */
/** ClusterResponse(clusterId, BrokerResponse controller, int cantidadBrokers, List<BrokerResponse> brokers) */
const CLUSTER_RESPONSE: ClusterInfo = {
  clusterId: 'abc',
  controller: { id: 1, host: 'kafka-1', port: 29092, rack: null },
  cantidadBrokers: 2,
  brokers: [{ id: 1, host: 'kafka-1', port: 29092, rack: null }, { id: 2, host: 'kafka-2', port: 29092, rack: null }]
};

/** TopicDetalleResponse(nombre, topicId, interno, protegido, particiones, factorReplicacion, mensajesTotales, detalleParticiones, configs) */
const TOPIC_DETALLE_RESPONSE: TopicoDetalle = {
  nombre: 'areasverdes.reportes.eventos', topicId: 'Xy12', interno: false, protegido: true,
  particiones: 6, factorReplicacion: 3, mensajesTotales: 10,
  detalleParticiones: [{ particion: 0, lider: 1, replicas: [1, 2, 3], isr: [1, 2], offsetInicio: 0, offsetFin: 10, mensajes: 10 }],
  configs: [
    { nombre: 'retention.ms', valor: '604800000', origen: 'DYNAMIC_TOPIC_CONFIG', porDefecto: false, sensible: false },
    { nombre: 'cleanup.policy', valor: 'delete', origen: 'DYNAMIC_TOPIC_CONFIG', porDefecto: false, sensible: false }
  ]
};

/** ConsumerGroupDetalleResponse(groupId, estado, String coordinador, estrategiaAsignacion, miembros, offsets, lagTotal) */
const GRUPO_DETALLE_RESPONSE: ConsumerGroupDetalle = {
  groupId: 'metricas-tiempo-real', estado: 'STABLE', coordinador: '1@kafka-1:29092', estrategiaAsignacion: 'cooperative-sticky',
  miembros: [{
    memberId: 'm-1', clientId: 'ms-metricas-0', host: '/172.18.0.10',
    asignaciones: [{ topico: 'areasverdes.reportes.eventos', particion: 0 }]
  }],
  offsets: [
    { topico: 'areasverdes.reportes.eventos', particion: 0, offsetComprometido: 5, logEndOffset: 9, lag: 4 },
    { topico: 'areasverdes.reportes.eventos', particion: 1, offsetComprometido: 3, logEndOffset: 3, lag: 0 }
  ],
  lagTotal: 4
};

/** ResetOffsetsResponse(groupId, topico, estrategia, List<OffsetReseteadoResponse(particion, offsetAnterior, offsetNuevo)>) */
const RESET_OFFSETS_RESPONSE: ResultadoResetOffsets = {
  groupId: 'metricas-tiempo-real', topico: 't1', estrategia: 'OFFSET',
  particiones: [{ particion: 0, offsetAnterior: 5, offsetNuevo: 10 }, { particion: 1, offsetAnterior: null, offsetNuevo: 10 }]
};

describe('KafkaAdminService', () => {
  let service: KafkaAdminService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(KafkaAdminService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('usa los endpoints de ms-kafka-admin con los cuerpos que esperan sus records', () => {
    service.cluster().subscribe(c => expect(c.controller?.id).toBe(1));
    http.expectOne(`${BASE}/cluster`).flush(CLUSTER_RESPONSE);

    service.listarTopicos().subscribe();
    const listar = http.expectOne(r => r.url === `${BASE}/topics`);
    expect(listar.request.params.get('incluirInternos')).toBe('true');
    listar.flush([]);

    service.detalleTopico('areasverdes.reportes.eventos').subscribe(d => {
      expect(d.particiones).toBe(6);
      expect(d.detalleParticiones.length).toBe(1);
      expect(d.configs.find(c => c.nombre === 'retention.ms')?.valor).toBe('604800000');
    });
    http.expectOne(`${BASE}/topics/areasverdes.reportes.eventos`).flush(TOPIC_DETALLE_RESPONSE);

    // TopicAdminController.actualizarConfigs(@RequestBody Map<String,String>): mapa plano, null = restablecer.
    service.actualizarConfigs('t1', { 'retention.ms': '1000', 'segment.ms': null }).subscribe(r => {
      expect(r.aplicadas).toEqual({ 'retention.ms': '1000' });
      expect(r.restablecidas).toEqual(['segment.ms']);
    });
    const patch = http.expectOne(`${BASE}/topics/t1/configs`);
    expect(patch.request.method).toBe('PATCH');
    expect(patch.request.body).toEqual({ 'retention.ms': '1000', 'segment.ms': null });
    patch.flush({ topico: 't1', aplicadas: { 'retention.ms': '1000' }, restablecidas: ['segment.ms'] });

    // ParticionesRequest(@NotNull Integer total)
    service.aumentarParticiones('t1', 6).subscribe(r => expect(r.particionesActuales).toBe(6));
    const part = http.expectOne(`${BASE}/topics/t1/particiones`);
    expect(part.request.method).toBe('POST');
    expect(part.request.body).toEqual({ total: 6 });
    part.flush({ nombre: 't1', particionesAnteriores: 3, particionesActuales: 6, dltAmpliada: 't1.DLT' } satisfies ParticionesActualizadas);

    // ResetOffsetsRequest(topico, estrategia, valor, crearSiNoExiste)
    service.resetOffsets('metricas-tiempo-real', { topico: 't1', estrategia: 'OFFSET', valor: '10', crearSiNoExiste: true }).subscribe(r => {
      expect(r.particiones.length).toBe(2);
    });
    const reset = http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real/reset-offsets`);
    expect(reset.request.method).toBe('POST');
    expect(reset.request.body).toEqual({ topico: 't1', estrategia: 'OFFSET', valor: '10', crearSiNoExiste: true });
    reset.flush(RESET_OFFSETS_RESPONSE);

    service.detalleGrupo('metricas-tiempo-real').subscribe(g => {
      expect(g.offsets[0].offsetComprometido).toBe(5);
      expect(g.offsets[0].logEndOffset).toBe(9);
      expect(g.miembros[0].asignaciones[0]).toEqual({ topico: 'areasverdes.reportes.eventos', particion: 0 });
    });
    http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real`).flush(GRUPO_DETALLE_RESPONSE);

    service.eliminarGrupo('g1').subscribe();
    expect(http.expectOne(`${BASE}/consumer-groups/g1`).request.method).toBe('DELETE');

    // VerificacionPlataformaResponse(cumple, List<VerificacionTopicoResponse(nombre, existe, cumple, diferencias)>)
    const verificacion: VerificacionPlataforma = {
      cumple: false,
      topicos: [{
        nombre: 'areasverdes.reportes.eventos', existe: true, cumple: false,
        diferencias: [{ propiedad: 'retention.ms', esperado: '604800000', actual: '86400000' }]
      }]
    };
    service.verificarPlataforma().subscribe(v => expect(v.topicos[0].diferencias[0].actual).toBe('86400000'));
    const ver = http.expectOne(`${BASE}/topics/plataforma/verificacion`);
    expect(ver.request.method).toBe('GET');
    ver.flush(verificacion);
  });
});

describe('mensajeErrorBackend', () => {
  const cuerpo = (status: number, message: string) => ({
    status, error: { timestamp: '2026-11-07T10:00:00Z', status, error: 'x', message }
  });

  it('muestra el message del ErrorResponse con una etiqueta según el status', () => {
    expect(mensajeErrorBackend(cuerpo(409, "'areasverdes.reportes.eventos' es parte de la plataforma: no se puede eliminar"), 'ms-kafka-admin'))
      .toBe("Operación rechazada: 'areasverdes.reportes.eventos' es parte de la plataforma: no se puede eliminar");
    expect(mensajeErrorBackend(cuerpo(400, 'total: debe ser al menos 1, nombre: solo admite letras'), 'ms-kafka-admin'))
      .toBe('Datos inválidos: total: debe ser al menos 1, nombre: solo admite letras.');
    expect(mensajeErrorBackend(cuerpo(503, 'El clúster Kafka no respondió en 5000 ms'), 'ms-kafka-admin'))
      .toBe('Kafka no disponible: El clúster Kafka no respondió en 5000 ms');
    expect(mensajeErrorBackend({ status: 503, error: null }, 'ms-kafka-admin')).toContain('503');
    expect(mensajeErrorBackend({ status: 0 }, 'ms-kafka-admin')).toContain('No hay conexión con ms-kafka-admin');
    expect(mensajeErrorBackend({ status: 409, error: JSON.stringify({ message: 'grupo activo' }) }, 'x'))
      .toBe('Operación rechazada: grupo activo');
    expect(mensajeErrorBackend(new Error('local'), 'x')).toBe('local');
  });
});

describe('DemoKafkaService', () => {
  it('crea los tópicos del contrato y los offsets avanzan con el tiempo', () => {
    jasmine.clock().install();
    jasmine.clock().mockDate(new Date('2026-11-07T10:00:00Z'));
    try {
      const demo = new DemoKafkaService();
      const nombres = demo.listarTopicos().map(t => t.nombre);
      expect(nombres).toContain('areasverdes.reportes.eventos');
      expect(nombres).toContain('areasverdes.metricas.area');
      const reportes = demo.detalleTopico('areasverdes.reportes.eventos')!;
      expect(reportes.particiones).toBe(6);
      expect(reportes.detalleParticiones.length).toBe(6);
      expect(reportes.protegido).toBeTrue();
      expect(reportes.configs.find(c => c.nombre === 'retention.ms')?.valor).toBe('604800000');
      expect(demo.detalleTopico('areasverdes.mantenimientos.eventos.DLT')!.particiones).toBe(3);
      expect(demo.detalleTopico('areasverdes.metricas.area')!.configs.find(c => c.nombre === 'cleanup.policy')?.valor)
        .toBe('compact');
      // Recién creado, el clúster demo cumple el contrato.
      expect(demo.verificarPlataforma().cumple).toBeTrue();
      // Plataforma: particiones y cleanup.policy los fija el contrato (409, como ms-kafka-admin).
      expect(() => demo.aumentarParticiones('areasverdes.metricas.area', 4)).toThrowMatching(e => (e as ErrorDemo).status === 409);
      expect(() => demo.actualizarConfigs('areasverdes.metricas.area', { 'cleanup.policy': 'delete' }))
        .toThrowMatching(e => (e as ErrorDemo).status === 409);
      expect(demo.actualizarConfigs('areasverdes.metricas.area', { 'segment.ms': null }))
        .toEqual({ topico: 'areasverdes.metricas.area', aplicadas: {}, restablecidas: ['segment.ms'] });
      const verificacion = demo.verificarPlataforma();
      expect(verificacion.cumple).toBeFalse();
      expect(verificacion.topicos.find(t => t.nombre === 'areasverdes.metricas.area')?.diferencias)
        .toEqual([{ propiedad: 'segment.ms', esperado: '3600000', actual: '604800000' }]);
      expect(() => demo.eliminarTopico('areasverdes.reportes.eventos')).toThrowMatching(e => (e as ErrorDemo).status === 409);
      // Tópico libre con DLT hermana: se amplía también la DLT (dltAmpliada).
      demo.crearTopico({ nombre: 'libre', particiones: 2, factorReplicacion: 1 });
      demo.crearTopico({ nombre: 'libre.DLT', particiones: 2, factorReplicacion: 1 });
      expect(demo.aumentarParticiones('libre', 4))
        .toEqual({ nombre: 'libre', particionesAnteriores: 2, particionesActuales: 4, dltAmpliada: 'libre.DLT' });
      expect(() => demo.aumentarParticiones('libre', 4)).toThrowMatching(e => (e as ErrorDemo).status === 400);
      expect(() => demo.crearTopico({ nombre: 'x', particiones: 1, factorReplicacion: 9 })).toThrowMatching(e => (e as ErrorDemo).status === 400);
      // Reset: grupo activo → 409; grupo inexistente → 404 salvo crearSiNoExiste.
      expect(() => demo.resetOffsets('metricas-tiempo-real', { topico: 'libre', estrategia: 'EARLIEST' }))
        .toThrowMatching(e => (e as ErrorDemo).status === 409);
      expect(() => demo.resetOffsets('nuevo', { topico: 'libre', estrategia: 'EARLIEST' }))
        .toThrowMatching(e => (e as ErrorDemo).status === 404);
      expect(demo.resetOffsets('nuevo', { topico: 'libre', estrategia: 'LATEST', crearSiNoExiste: true })?.particiones.length).toBe(4);

      const grupo = demo.detalleGrupo('metricas-tiempo-real')!;
      const asignadas = grupo.miembros.flatMap(m => m.asignaciones).length;
      expect(asignadas).toBe(grupo.offsets.length);
      expect(typeof grupo.coordinador).toBe('string');

      const antes = demo.resumen().totalEventosProcesados;
      jasmine.clock().tick(5000);
      const r = demo.resumen();
      expect(r.totalEventosProcesados).toBeGreaterThan(antes);
      expect(r.eventosPorMinuto).toBeGreaterThan(0);
      expect(r.eventosReportes + r.eventosMantenimientos).toBe(r.totalEventosProcesados);
      expect(r.areas.length).toBeGreaterThan(0);
      expect('mantenimientosProgramados' in r.areas[0]).toBeFalse();
      expect(demo.areasMetricas().length).toBeGreaterThan(0);

      const invalido = demo.enviarInvalido('validacion');
      expect(invalido.mensaje).toContain('areasverdes.reportes.eventos.DLT');
      const conDlt = demo.resumen();
      // Una copia por grupo que lee el tópico; eventosDlt solo cuenta la del grupo metricas-tiempo-real.
      expect(conDlt.eventosDlt).toBe(1);
      expect(conDlt.eventosDltPorGrupo).toEqual({ 'metricas-tiempo-real': 1, 'areas-reportes-sync': 1 });
      expect(conDlt.ultimosMensajesDlt.map(m => m.grupoOriginal).sort()).toEqual(['areas-reportes-sync', 'metricas-tiempo-real']);
      expect(conDlt.ultimosMensajesDlt[0].topicoDlt).toBe('areasverdes.reportes.eventos.DLT');

      expect(() => demo.iniciarSimulador(501, 2)).toThrowMatching(e => (e as ErrorDemo).status === 400);
      demo.iniciarSimulador(50, 2);
      expect(demo.estadoSimulador().activo).toBeTrue();
      expect(() => demo.iniciarSimulador(50, 2)).toThrowMatching(e => (e as ErrorDemo).status === 409);
      jasmine.clock().tick(3000);
      demo.resumen();
      expect(demo.estadoSimulador().activo).toBeFalse();
    } finally {
      jasmine.clock().uninstall();
    }
  });
});
