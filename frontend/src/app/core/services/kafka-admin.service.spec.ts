import { TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { KafkaAdminService } from './kafka-admin.service';
import { DemoKafkaService } from '../demo/demo-kafka.service';
import {
  ClusterInfo, ConsumerGroupDetalle, ResultadoResetOffsets, TopicoDetalle
} from '../models/kafka.model';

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
    part.flush({ nombre: 't1', particionesAnteriores: 3, particionesActuales: 6 });

    service.resetOffsets('metricas-tiempo-real', { topico: 't1', estrategia: 'OFFSET', valor: '10' }).subscribe(r => {
      expect(r.particiones.length).toBe(2);
    });
    const reset = http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real/reset-offsets`);
    expect(reset.request.method).toBe('POST');
    expect(reset.request.body).toEqual({ topico: 't1', estrategia: 'OFFSET', valor: '10' });
    reset.flush(RESET_OFFSETS_RESPONSE);

    service.detalleGrupo('metricas-tiempo-real').subscribe(g => {
      expect(g.offsets[0].offsetComprometido).toBe(5);
      expect(g.offsets[0].logEndOffset).toBe(9);
      expect(g.miembros[0].asignaciones[0]).toEqual({ topico: 'areasverdes.reportes.eventos', particion: 0 });
    });
    http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real`).flush(GRUPO_DETALLE_RESPONSE);

    service.eliminarGrupo('g1').subscribe();
    expect(http.expectOne(`${BASE}/consumer-groups/g1`).request.method).toBe('DELETE');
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
      expect(demo.aumentarParticiones('areasverdes.metricas.area', 4))
        .toEqual({ nombre: 'areasverdes.metricas.area', particionesAnteriores: 3, particionesActuales: 4 });
      expect(demo.actualizarConfigs('areasverdes.metricas.area', { 'segment.ms': null }))
        .toEqual({ topico: 'areasverdes.metricas.area', aplicadas: {}, restablecidas: ['segment.ms'] });
      expect(() => demo.eliminarTopico('areasverdes.reportes.eventos')).toThrow();

      const grupo = demo.detalleGrupo('metricas-tiempo-real')!;
      const asignadas = grupo.miembros.flatMap(m => m.asignaciones).length;
      expect(asignadas).toBe(grupo.offsets.length);
      expect(typeof grupo.coordinador).toBe('string');

      const antes = demo.resumen().totalEventosProcesados;
      jasmine.clock().tick(5000);
      const r = demo.resumen();
      expect(r.totalEventosProcesados).toBeGreaterThan(antes);
      expect(r.eventosUltimoMinuto).toBeGreaterThan(0);
      expect(demo.areasMetricas().length).toBe(4);

      demo.enviarInvalido();
      expect(demo.resumen().mensajesEnDlt).toBe(1);
      expect(demo.resumen().ultimosMensajesDlt[0].topicoDlt).toBe('areasverdes.reportes.eventos.DLT');

      demo.iniciarSimulador(50, 2);
      expect(demo.estadoSimulador().activo).toBeTrue();
      jasmine.clock().tick(3000);
      demo.resumen();
      expect(demo.estadoSimulador().activo).toBeFalse();
    } finally {
      jasmine.clock().uninstall();
    }
  });
});
