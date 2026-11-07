import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';

import { KafkaPanelComponent } from './kafka-panel.component';
import { TopicoDetalle } from '../../../core/models/kafka.model';

const BASE = 'http://localhost:8085/api/kafka';

/** Misma forma que TopicDetalleResponse de ms-kafka-admin. */
const detalle = (nombre: string, protegido: boolean): TopicoDetalle => ({
  nombre, topicId: 'id-' + nombre, interno: false, protegido, particiones: 6, factorReplicacion: 3, mensajesTotales: 10,
  detalleParticiones: [{ particion: 0, lider: 1, replicas: [1, 2, 3], isr: [1, 2], offsetInicio: 0, offsetFin: 10, mensajes: 10 }],
  configs: [
    { nombre: 'retention.ms', valor: '604800000', origen: 'DYNAMIC_TOPIC_CONFIG', porDefecto: false, sensible: false },
    { nombre: 'cleanup.policy', valor: 'delete', origen: 'DEFAULT_CONFIG', porDefecto: true, sensible: false }
  ]
});

describe('KafkaPanelComponent', () => {
  let component: KafkaPanelComponent;
  let fixture: ComponentFixture<KafkaPanelComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [KafkaPanelComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])]
    }).compileComponents();

    fixture = TestBed.createComponent(KafkaPanelComponent);
    component = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  afterEach(() => fixture.destroy());

  const cargarInicial = () => {
    // ClusterResponse(clusterId, controller, cantidadBrokers, brokers)
    http.expectOne(`${BASE}/cluster`).flush({
      clusterId: 'abc', controller: { id: 2, host: 'kafka-2', port: 29092, rack: null }, cantidadBrokers: 2,
      brokers: [{ id: 1, host: 'kafka-1', port: 29092, rack: null }, { id: 2, host: 'kafka-2', port: 29092, rack: null }]
    });
    // TopicResumenResponse(nombre, particiones, factorReplicacion, interno, protegido)
    http.expectOne(r => r.url === `${BASE}/topics`).flush([
      { nombre: 'areasverdes.reportes.eventos', particiones: 6, factorReplicacion: 3, interno: false, protegido: true },
      { nombre: '__consumer_offsets', particiones: 50, factorReplicacion: 3, interno: true, protegido: true }
    ]);
    http.expectOne(`${BASE}/consumer-groups`).flush([
      { groupId: 'metricas-tiempo-real', estado: 'STABLE', miembros: 3, lagTotal: 4 }
    ]);
    fixture.detectChanges();
  };

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('carga clúster, tópicos (ocultando internos) y consumer groups', () => {
    cargarInicial();
    expect(component.cluster?.brokers.length).toBe(2);
    expect(component.topicosVisibles.map(t => t.nombre)).toEqual(['areasverdes.reportes.eventos']);
    component.mostrarInternos = true;
    expect(component.topicosVisibles.length).toBe(2);
    expect(fixture.nativeElement.textContent).toContain('metricas-tiempo-real');
    expect(component.controladorId).toBe(2);
    expect(fixture.nativeElement.querySelector('.broker.controlador')?.textContent).toContain('Broker 2');
  });

  it('muestra el detalle real del tópico y no elimina un tópico protegido', () => {
    cargarInicial();
    component.seleccionarTopico('areasverdes.reportes.eventos');
    http.expectOne(`${BASE}/topics/areasverdes.reportes.eventos`).flush(detalle('areasverdes.reportes.eventos', true));
    fixture.detectChanges();
    expect(component.retentionMs).toBe('604800000');
    expect(component.cleanupPolicy).toBe('delete');
    expect(component.nuevasParticiones).toBe(7);
    expect(component.isrIncompleto(component.topico!.detalleParticiones[0])).toBeTrue();
    const texto: string = fixture.nativeElement.textContent;
    expect(texto).toContain('retention.ms');
    expect(texto).toContain('604800000');
    expect(texto).not.toContain('[object Object]');

    spyOn(window, 'confirm').and.returnValue(true);
    component.eliminarTopico();
    expect(component.error).toContain('plataforma');
    http.expectNone(r => r.method === 'DELETE');
  });

  it('no elimina el tópico si el usuario cancela la confirmación', () => {
    cargarInicial();
    component.topico = detalle('libre', false);
    const confirmar = spyOn(window, 'confirm').and.returnValue(false);
    component.eliminarTopico();
    expect(confirmar).toHaveBeenCalled();
    http.expectNone(r => r.method === 'DELETE');
  });

  it('valida retention.ms, envía el mapa plano en el PATCH y recarga el detalle', () => {
    cargarInicial();
    component.topico = detalle('t', false);
    component.retentionMs = 'abc';
    component.guardarConfigs();
    expect(component.error).toContain('retention.ms');
    http.expectNone(`${BASE}/topics/t/configs`);

    component.retentionMs = '86400000';
    component.cleanupPolicy = 'compact';
    component.guardarConfigs();
    const req = http.expectOne(`${BASE}/topics/t/configs`);
    expect(req.request.body).toEqual({ 'cleanup.policy': 'compact', 'retention.ms': '86400000' });
    req.flush({ topico: 't', aplicadas: { 'cleanup.policy': 'compact', 'retention.ms': '86400000' }, restablecidas: [] });
    http.expectOne(`${BASE}/topics/t`).flush(detalle('t', false));
    expect(component.topico?.particiones).toBe(6);
  });

  it('aumenta particiones enviando {total} y recarga el detalle', () => {
    cargarInicial();
    component.topico = detalle('t', false);
    component.nuevasParticiones = 8;
    spyOn(window, 'confirm').and.returnValue(true);
    component.aumentarParticiones();
    const req = http.expectOne(`${BASE}/topics/t/particiones`);
    expect(req.request.body).toEqual({ total: 8 });
    req.flush({ nombre: 't', particionesAnteriores: 6, particionesActuales: 8 });
    expect(component.info).toContain('6 a 8');
    http.expectOne(`${BASE}/topics/t`).flush(detalle('t', false));
    http.expectOne(r => r.url === `${BASE}/topics`).flush([]);
  });

  it('resetea offsets solo tras confirmar', () => {
    cargarInicial();
    component.seleccionarGrupo('metricas-tiempo-real');
    // ConsumerGroupDetalleResponse / OffsetParticionResponse(topico, particion, offsetComprometido, logEndOffset, lag)
    http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real`).flush({
      groupId: 'metricas-tiempo-real', estado: 'EMPTY', coordinador: '1@kafka-1:29092', estrategiaAsignacion: null, miembros: [],
      offsets: [{ topico: 'areasverdes.reportes.eventos', particion: 0, offsetComprometido: 5, logEndOffset: 9, lag: 4 }],
      lagTotal: 4
    });
    fixture.detectChanges();
    expect(component.resetTopico).toBe('areasverdes.reportes.eventos');
    expect(fixture.nativeElement.textContent).toContain('1@kafka-1:29092');

    spyOn(window, 'confirm').and.returnValue(true);
    component.resetEstrategia = 'OFFSET';
    component.resetValor = 3;
    component.resetearOffsets();
    const req = http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real/reset-offsets`);
    expect(req.request.body).toEqual({ topico: 'areasverdes.reportes.eventos', estrategia: 'OFFSET', valor: '3' });
    // ResetOffsetsResponse(groupId, topico, estrategia, particiones)
    req.flush({
      groupId: 'metricas-tiempo-real', topico: 'areasverdes.reportes.eventos', estrategia: 'OFFSET',
      particiones: [{ particion: 0, offsetAnterior: 5, offsetNuevo: 3 }, { particion: 1, offsetAnterior: null, offsetNuevo: 3 }]
    });
    expect(component.info).toContain('2 particiones');
  });

  it('deriva el consumidor de cada partición desde miembros[].asignaciones', () => {
    cargarInicial();
    component.seleccionarGrupo('metricas-tiempo-real');
    http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real`).flush({
      groupId: 'metricas-tiempo-real', estado: 'STABLE', coordinador: '2@kafka-2:29092', estrategiaAsignacion: 'cooperative-sticky',
      miembros: [
        { memberId: 'a', clientId: 'ms-metricas-0', host: '/10.0.0.1', asignaciones: [{ topico: 'areasverdes.reportes.eventos', particion: 0 }] },
        { memberId: 'b', clientId: 'ms-metricas-1', host: '/10.0.0.2', asignaciones: [{ topico: 'areasverdes.reportes.eventos', particion: 1 }] }
      ],
      offsets: [
        { topico: 'areasverdes.reportes.eventos', particion: 0, offsetComprometido: 5, logEndOffset: 9, lag: 4 },
        { topico: 'areasverdes.reportes.eventos', particion: 1, offsetComprometido: 7, logEndOffset: 7, lag: 0 }
      ],
      lagTotal: 4
    });
    fixture.detectChanges();
    expect(component.consumidorDe(component.grupo!.offsets[1])).toBe('ms-metricas-1');
    const texto: string = fixture.nativeElement.textContent;
    expect(texto).toContain('areasverdes.reportes.eventos-0');
    expect(texto).not.toContain('[object Object]');
  });
});
