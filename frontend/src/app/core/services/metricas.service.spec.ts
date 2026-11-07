import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpDownloadProgressEvent, HttpEventType, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { MetricasService } from './metricas.service';
import { ActualizacionMetricas, MetricasArea, MetricasResumen } from '../models/metricas.model';

const BASE = 'http://localhost:8084/api/metricas';

/** Misma forma que MetricasGlobalesResponse (ms-metricas/.../dto). */
const resumen = (eventosUltimoMinuto: number): MetricasResumen => ({
  totalEventosProcesados: 10, eventosDuplicadosDescartados: 0, eventosUltimoMinuto,
  eventosPorTipo: { REPORTE_CREADO: 3 }, reportesTotales: 3,
  reportesPorEstado: { PENDIENTE: 2, RESUELTO: 1 }, reportesPorCategoria: { BASURA: 3 }, reportesPorArea: { '1': 3 },
  mantenimientosProgramados: 0, mantenimientosEnCurso: 1, mantenimientosCompletados: 0, tiempoPromedioResolucionSegundos: null,
  mensajesEnDlt: 0, ultimosMensajesDlt: [], ultimoEvento: null, generadoEn: '2026-11-07T10:00:00Z'
});

const progreso = (partialText: string): HttpDownloadProgressEvent =>
  ({ type: HttpEventType.DownloadProgress, loaded: partialText.length, partialText });

describe('MetricasService', () => {
  let service: MetricasService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({ providers: [provideHttpClient(), provideHttpClientTesting()] });
    service = TestBed.inject(MetricasService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('pide el stream con el header Accept SSE, sin token en la URL, y emite "en-vivo" por cada evento', () => {
    const recibidas: ActualizacionMetricas[] = [];
    const sub = service.stream().subscribe(a => recibidas.push(a));

    const req = http.expectOne(`${BASE}/stream`);
    expect(req.request.urlWithParams).toBe(`${BASE}/stream`);
    expect(req.request.headers.get('Accept')).toBe('text/event-stream');
    expect(req.request.reportProgress).toBeTrue();
    expect(req.request.responseType).toBe('text');

    const primero = `event: metricas\ndata: ${JSON.stringify(resumen(5))}\n\n`;
    req.event(progreso(primero));
    // partialText es acumulativo: solo se parsea lo nuevo.
    const segundo = primero + `: ping\n\nevent: metricas\ndata: ${JSON.stringify(resumen(8))}\n\n`;
    req.event(progreso(segundo));

    const enVivo = recibidas.filter(a => a.modo === 'en-vivo');
    expect(enVivo.map(a => a.resumen?.eventosUltimoMinuto)).toEqual([5, 8]);
    expect(recibidas[0].modo).toBe('conectando');

    sub.unsubscribe();
    expect(req.cancelled).toBeTrue();
  });

  it('si el SSE falla pasa a polling cada 2 s y reintenta el SSE con backoff', fakeAsync(() => {
    const recibidas: ActualizacionMetricas[] = [];
    const sub = service.stream().subscribe(a => recibidas.push(a));

    http.expectOne(`${BASE}/stream`).flush('', { status: 503, statusText: 'Service Unavailable' });

    tick(0);
    http.expectOne(BASE).flush(resumen(3));
    expect(recibidas[recibidas.length - 1]).toEqual({ modo: 'polling', resumen: resumen(3) });

    // A los 1000 ms (backoff inicial) se reintenta el SSE; el polling sigue mientras tanto.
    tick(1000);
    const reintento = http.expectOne(`${BASE}/stream`);

    tick(1000);
    http.expectOne(BASE).flush('', { status: 0, statusText: 'Unknown Error' });
    expect(recibidas[recibidas.length - 1].modo).toBe('desconectado');

    // Cuando el SSE vuelve, se detiene el polling.
    const txt = `event: metricas\ndata: ${JSON.stringify(resumen(9))}\n\n`;
    reintento.event(progreso(txt));
    expect(recibidas[recibidas.length - 1].modo).toBe('en-vivo');
    tick(4000);
    http.expectNone(BASE);

    sub.unsubscribe();
  }));

  it('al desuscribirse cancela el reintento pendiente', fakeAsync(() => {
    const sub = service.stream().subscribe();
    http.expectOne(`${BASE}/stream`).flush('', { status: 500, statusText: 'Error' });
    tick(0);
    http.expectOne(BASE).flush(resumen(1));
    sub.unsubscribe();
    tick(60000);
    expect(http.match(`${BASE}/stream`).length).toBe(0);
    expect(http.match(BASE).length).toBe(0);
  }));

  it('lee el detalle por área desde GET /api/metricas/areas', () => {
    let areas: MetricasArea[] = [];
    service.obtenerAreas().subscribe(a => (areas = a));
    http.expectOne(`${BASE}/areas`).flush([{
      areaVerdeId: 1, areaNombre: 'Plaza Ñuñoa', reportesTotales: 2, reportesPorEstado: { PENDIENTE: 2 },
      reportesPorCategoria: { PODA: 2 }, mantenimientosProgramados: 1, mantenimientosEnCurso: 0, mantenimientosCompletados: 0,
      tiempoPromedioResolucionSegundos: null, eventosProcesados: 3, actualizadoEn: '2026-11-07T10:00:00Z'
    } satisfies MetricasArea]);
    expect(areas[0].areaNombre).toBe('Plaza Ñuñoa');
  });

  it('controla el simulador con los parámetros por query', () => {
    service.iniciarSimulador(20, 30).subscribe();
    const req = http.expectOne(r => r.url === `${BASE}/simulador/iniciar`);
    expect(req.request.method).toBe('POST');
    expect(req.request.params.get('eventosPorSegundo')).toBe('20');
    expect(req.request.params.get('duracionSegundos')).toBe('30');
    req.flush({});

    service.detenerSimulador().subscribe();
    http.expectOne(`${BASE}/simulador/detener`).flush({});
    service.enviarInvalido().subscribe();
    http.expectOne(`${BASE}/simulador/invalido`).flush({
      tipo: 'json', topico: 'areasverdes.reportes.eventos', key: null, contenido: '{x',
      topicoDltEsperado: 'areasverdes.reportes.eventos.DLT'
    });
  });

  it('rechaza parámetros inválidos del simulador sin llamar al backend', () => {
    let error: unknown;
    service.iniciarSimulador(0, 10).subscribe({ error: e => (error = e) });
    expect(error).toBeTruthy();
    http.expectNone(`${BASE}/simulador/iniciar`);
  });
});
