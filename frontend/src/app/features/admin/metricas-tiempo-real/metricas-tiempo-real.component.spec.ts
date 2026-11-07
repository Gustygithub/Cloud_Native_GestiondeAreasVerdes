import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';

import { MetricasTiempoRealComponent, PUNTOS_SPARKLINE } from './metricas-tiempo-real.component';
import { MetricasResumen } from '../../../core/models/metricas.model';

const BASE = 'http://localhost:8084/api/metricas';

/** Misma forma que MetricasGlobalesResponse (ms-metricas/.../dto). */
const resumen = (eventosPorMinuto: number): MetricasResumen => ({
  totalEventosProcesados: 42, eventosDuplicadosDescartados: 0, eventosPorMinuto, eventosReportes: 30, eventosMantenimientos: 12,
  eventosPorTipo: { REPORTE_CREADO: 4 }, reportesTotales: 4,
  reportesPorEstado: { PENDIENTE: 3, RESUELTO: 1 }, reportesPorCategoria: { BASURA: 2, PODA: 2 }, reportesPorArea: { '1': 4 },
  mantenimientosProgramados: 0, mantenimientosEnCurso: 2, mantenimientosCompletados: 1, tiempoPromedioResolucionSegundos: 5400,
  eventosDlt: 7,
  eventosDltPorGrupo: { 'metricas-tiempo-real': 7, 'areas-reportes-sync': 5 },
  ultimosMensajesDlt: [{
    topicoDlt: 'areasverdes.reportes.eventos.DLT', topicoOriginal: 'areasverdes.reportes.eventos', particionOriginal: 2,
    offsetOriginal: 15, grupoOriginal: 'areas-reportes-sync', key: '1', excepcion: 'DeserializationException',
    causa: 'JSON inválido', valor: '{x', recibidoEn: '2026-11-07T10:00:00Z'
  }],
  ultimoEvento: null,
  // MetricasAreaSnapshot (vista global por área)
  areas: [{
    areaVerdeId: 1, areaNombre: 'Plaza Ñuñoa', reportesTotales: 4, reportesPorEstado: { PENDIENTE: 3 },
    reportesPorCategoria: { BASURA: 2 }, mantenimientosEnCurso: 2, mantenimientosCompletados: 1,
    tiempoPromedioResolucionSegundos: 5400, actualizadoEn: '2026-11-07T10:00:00Z'
  }],
  actualizadoEn: '2026-11-07T10:00:00Z'
});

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

  it('muestra KPIs, barras, DLT por grupo y la tabla por área (resumen.areas) al recibir un resumen', () => {
    component.aplicar(resumen(12));
    fixture.detectChanges();
    http.expectNone(`${BASE}/areas`);
    const html: string = fixture.nativeElement.textContent;
    expect(html).toContain('42');
    expect(html).toContain('areasverdes.reportes.eventos.DLT');
    const kpis = [...fixture.nativeElement.querySelectorAll('.kpi')].map((k: HTMLElement) => k.textContent ?? '');
    expect(kpis.find(t => t.includes('Eventos / min'))).toContain('12');
    expect(kpis.find(t => t.includes('Enviados a DLT'))).toContain('7');
    expect(html).toContain('Plaza Ñuñoa');
    expect(html).toContain('1 h 30 min');
    expect(component.barrasEstado().find(b => b.clave === 'PENDIENTE')?.pct).toBe(75);
    expect(html).toContain('areas-reportes-sync');
    expect(component.dltPorGrupo()).toEqual([
      { grupo: 'metricas-tiempo-real', total: 7 }, { grupo: 'areas-reportes-sync', total: 5 }
    ]);
  });

  it('cuenta solo las muestras nuevas (no los reemplazos) para desplazar el gráfico', () => {
    component.aplicar(resumen(1), 1000);
    component.aplicar(resumen(2), 1500); // reemplaza el último punto
    expect(component.muestras()).toBe(0);
    component.aplicar(resumen(3), 2500);
    component.aplicar(resumen(4), 3500);
    expect(component.muestras()).toBe(2);
  });

  it('dibuja las barras con transform (scaleX), no con width', () => {
    component.aplicar(resumen(1));
    fixture.detectChanges();
    const barra: HTMLElement = fixture.nativeElement.querySelector('.barra-fill');
    expect(barra.style.transform).toContain('scaleX(');
    expect(barra.style.width).toBe('');
  });

  it('muestra legible el error del backend (409 simulador en ejecución, 400 validación)', () => {
    component.eventosPorSegundo = 10;
    component.iniciarSimulador();
    http.expectOne(r => r.url === `${BASE}/simulador/iniciar`).flush(
      { timestamp: '2026-11-07T10:00:00Z', status: 409, error: 'Conflict', message: 'El simulador ya está corriendo; deténgalo antes de iniciar otra corrida' },
      { status: 409, statusText: 'Conflict' });
    expect(component.error()).toBe('Operación rechazada: El simulador ya está corriendo; deténgalo antes de iniciar otra corrida');

    component.eventosPorSegundo = 900;
    component.iniciarSimulador();
    http.expectOne(r => r.url === `${BASE}/simulador/iniciar`).flush(
      { timestamp: '2026-11-07T10:00:00Z', status: 400, error: 'Bad Request', message: 'eventosPorSegundo: debe estar entre 1 y 500' },
      { status: 400, statusText: 'Bad Request' });
    expect(component.error()).toBe('Datos inválidos: eventosPorSegundo: debe estar entre 1 y 500.');
  });

  it('conserva como máximo 60 puntos y agrupa muestras de menos de 1 s', () => {
    component.aplicar(resumen(1), 1000);
    component.aplicar(resumen(2), 1500); // reemplaza el último punto
    expect(component.historial()).toEqual([2]);
    for (let i = 0; i < 80; i++) component.aplicar(resumen(i), 3000 + i * 1000);
    expect(component.historial().length).toBe(PUNTOS_SPARKLINE);
    expect(component.sparkline().linea).not.toBe('');
  });

  it('pausa y reanuda el gráfico sin dejar de recibir datos', () => {
    component.aplicar(resumen(3), 1000);
    component.aplicar(resumen(5), 2000);
    component.alternarPausa();
    fixture.detectChanges();
    expect(component.pausado()).toBeTrue();
    component.aplicar(resumen(9), 3000);
    expect(component.historial()).toEqual([3, 5, 9]);
    expect(component.serie()).toEqual([3, 5]);
    expect(component.resumenSerie().actual).toBe(5);
    const boton: HTMLButtonElement = fixture.nativeElement.querySelector('.chart-head button');
    expect(boton.textContent).toContain('Reanudar');
    expect(boton.getAttribute('aria-pressed')).toBe('true');
    boton.click();
    fixture.detectChanges();
    expect(component.pausado()).toBeFalse();
    expect(component.serie()).toEqual([3, 5, 9]);
    expect(component.ultimasMuestras()[0]).toEqual({ etiqueta: 'Actual', valor: 9 });
    expect(boton.textContent).toContain('Pausar');
  });

  it('usa tokens de color por estado y muestra el indicador de conexión como status', () => {
    expect(component.colorEstado('EN_REVISION')).toBe('var(--st-revision)');
    expect(component.colorEstado('PENDIENTE')).toBe('var(--st-pendiente)');
    const estado: HTMLElement = fixture.nativeElement.querySelector('.conexion');
    expect(estado.getAttribute('role')).toBe('status');
    expect(estado.querySelector('.live-dot')).not.toBeNull();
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
