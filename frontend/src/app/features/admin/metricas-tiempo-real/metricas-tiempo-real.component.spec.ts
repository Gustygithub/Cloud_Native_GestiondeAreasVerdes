import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';

import { MetricasTiempoRealComponent, PUNTOS_SPARKLINE } from './metricas-tiempo-real.component';
import { MetricasArea, MetricasResumen } from '../../../core/models/metricas.model';

const BASE = 'http://localhost:8084/api/metricas';

/** Misma forma que MetricasGlobalesResponse (ms-metricas/.../dto). */
const resumen = (eventosUltimoMinuto: number): MetricasResumen => ({
  totalEventosProcesados: 42, eventosDuplicadosDescartados: 0, eventosUltimoMinuto,
  eventosPorTipo: { REPORTE_CREADO: 4 }, reportesTotales: 4,
  reportesPorEstado: { PENDIENTE: 3, RESUELTO: 1 }, reportesPorCategoria: { BASURA: 2, PODA: 2 }, reportesPorArea: { '1': 4 },
  mantenimientosProgramados: 0, mantenimientosEnCurso: 2, mantenimientosCompletados: 1, tiempoPromedioResolucionSegundos: 5400,
  mensajesEnDlt: 7,
  ultimosMensajesDlt: [{
    topicoDlt: 'areasverdes.reportes.eventos.DLT', topicoOriginal: 'areasverdes.reportes.eventos', particionOriginal: 2,
    offsetOriginal: 15, key: '1', excepcion: 'DeserializationException', causa: 'JSON inválido', valor: '{x',
    recibidoEn: '2026-11-07T10:00:00Z'
  }],
  ultimoEvento: null,
  generadoEn: '2026-11-07T10:00:00Z'
});

/** Misma forma que MetricasAreaResponse. */
const AREAS: MetricasArea[] = [{
  areaVerdeId: 1, areaNombre: 'Plaza Ñuñoa', reportesTotales: 4, reportesPorEstado: { PENDIENTE: 3 },
  reportesPorCategoria: { BASURA: 2 }, mantenimientosProgramados: 0, mantenimientosEnCurso: 2, mantenimientosCompletados: 1,
  tiempoPromedioResolucionSegundos: 5400, eventosProcesados: 7, actualizadoEn: '2026-11-07T10:00:00Z'
}];

describe('MetricasTiempoRealComponent', () => {
  let component: MetricasTiempoRealComponent;
  let fixture: ComponentFixture<MetricasTiempoRealComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [MetricasTiempoRealComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([])]
    }).compileComponents();

    fixture = TestBed.createComponent(MetricasTiempoRealComponent);
    component = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  afterEach(() => fixture.destroy());

  it('should create', () => {
    expect(component).toBeTruthy();
    expect(component.modo()).toBe('conectando');
  });

  it('muestra KPIs, barras, DLT y la tabla por área (GET /areas) al recibir un resumen', () => {
    component.aplicar(resumen(12));
    http.expectOne(`${BASE}/areas`).flush(AREAS);
    fixture.detectChanges();
    const html: string = fixture.nativeElement.textContent;
    expect(html).toContain('42');
    expect(html).toContain('areasverdes.reportes.eventos.DLT');
    const kpis = [...fixture.nativeElement.querySelectorAll('.kpi')].map((k: HTMLElement) => k.textContent ?? '');
    expect(kpis.find(t => t.includes('Eventos / min'))).toContain('12');
    expect(kpis.find(t => t.includes('Enviados a DLT'))).toContain('7');
    expect(html).toContain('Plaza Ñuñoa');
    expect(html).toContain('1 h 30 min');
    expect(component.barrasEstado().find(b => b.clave === 'PENDIENTE')?.pct).toBe(75);
  });

  it('conserva como máximo 60 puntos y agrupa muestras de menos de 1 s', () => {
    component.aplicar(resumen(1), 1000);
    component.aplicar(resumen(2), 1500); // reemplaza el último punto
    expect(component.historial()).toEqual([2]);
    for (let i = 0; i < 80; i++) component.aplicar(resumen(i), 3000 + i * 1000);
    expect(component.historial().length).toBe(PUNTOS_SPARKLINE);
    expect(component.sparkline().linea).not.toBe('');
  });

  it('formatea duraciones', () => {
    expect(component.formatoDuracion(null)).toBe('—');
    expect(component.formatoDuracion(45)).toBe('45 s');
    expect(component.formatoDuracion(600)).toBe('10 min');
    expect(component.formatoDuracion(3 * 86400 + 7200)).toBe('3 d 2 h');
  });

  it('cancela el stream al destruirse', () => {
    const req = http.expectOne(r => r.url.endsWith('/api/metricas/stream'));
    fixture.destroy();
    expect(req.cancelled).toBeTrue();
  });
});
