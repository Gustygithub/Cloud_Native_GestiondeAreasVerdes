import { ComponentFixture, TestBed, fakeAsync, flushMicrotasks } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { MetricasTiempoRealComponent, PUNTOS_SPARKLINE } from './metricas-tiempo-real.component';
import { EstadoSimulador, MetricasResumen } from '../../../core/models/metricas.model';
import { ConfirmacionService, MensajesSeguimiento, NotificacionesService } from '../../../shared/feedback';
import { crearConfirmacionFalsa, crearNotificacionesFalso } from '../../../shared/feedback/feedback.testing';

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

const estado = (over: Partial<EstadoSimulador> = {}): EstadoSimulador => ({
  activo: false, eventosPorSegundo: 10, duracionSegundos: 60, iniciadoEn: null, finalizaEn: null,
  eventosEnviados: 0, erroresDeEnvio: 0, maxEventosPorSegundo: 500, ...over
});

describe('MetricasTiempoRealComponent', () => {
  let component: MetricasTiempoRealComponent;
  let fixture: ComponentFixture<MetricasTiempoRealComponent>;
  let http: HttpTestingController;
  let notif: jasmine.SpyObj<NotificacionesService>;
  let confirmacion: jasmine.SpyObj<ConfirmacionService>;

  const el = (sel: string): HTMLElement => fixture.nativeElement.querySelector(sel);
  /** Mensajes pasados al último notificaciones.seguir(...). */
  const ultimoSeguir = () => notif.seguir.calls.mostRecent().args[0] as MensajesSeguimiento<EstadoSimulador>;

  beforeEach(async () => {
    notif = crearNotificacionesFalso();
    confirmacion = crearConfirmacionFalsa(true);
    await TestBed.configureTestingModule({
      imports: [MetricasTiempoRealComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: NotificacionesService, useValue: notif },
        { provide: ConfirmacionService, useValue: confirmacion }]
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

  it('muestra legible el error del backend en el toast (409 simulador en ejecución, 400 validación)', () => {
    component.eventosPorSegundo = 10;
    component.iniciarSimulador();
    http.expectOne(r => r.url === `${BASE}/simulador/iniciar`).flush(
      { timestamp: '2026-11-07T10:00:00Z', status: 409, error: 'Conflict', message: 'El simulador ya está corriendo; deténgalo antes de iniciar otra corrida' },
      { status: 409, statusText: 'Conflict' });
    const textoError = ultimoSeguir().error as (e: unknown) => string;
    expect(textoError({ status: 409, error: { message: 'El simulador ya está corriendo; deténgalo antes de iniciar otra corrida' } }))
      .toBe('No se pudo iniciar la simulación. Operación rechazada: El simulador ya está corriendo; deténgalo antes de iniciar otra corrida');
    expect(textoError({ status: 400, error: { message: 'eventosPorSegundo: debe estar entre 1 y 500' } }))
      .toBe('No se pudo iniciar la simulación. Datos inválidos: eventosPorSegundo: debe estar entre 1 y 500.');
    expect(component.procesando()).toBeFalse();
  });

  it('inicia la simulación con toast de seguimiento y etiqueta "Iniciando…" mientras espera', () => {
    component.eventosPorSegundo = 20;
    component.duracionSegundos = 30;
    component.iniciarSimulador();
    fixture.detectChanges();
    expect(component.accionEnCurso()).toBe('iniciar');
    expect(el('.js-iniciar').textContent).toContain('Iniciando…');
    expect(el('.js-iniciar').hasAttribute('disabled')).toBeTrue();
    expect(el('fieldset').getAttribute('aria-busy')).toBe('true');
    // doble envío: no se dispara otra petición
    component.iniciarSimulador();
    const req = http.expectOne(r => r.url === `${BASE}/simulador/iniciar`);
    expect(req.request.params.get('eventosPorSegundo')).toBe('20');
    req.flush(estado({ activo: true, eventosPorSegundo: 20, duracionSegundos: 30 }));
    fixture.detectChanges();
    const m = ultimoSeguir();
    expect(m.cargando).toBe('Iniciando simulación…');
    expect((m.exito as (e: EstadoSimulador) => string)(estado({ eventosPorSegundo: 20, duracionSegundos: 30 })))
      .toBe('Simulación iniciada: 20 eventos/s durante 30 s');
    expect(component.simulador()?.activo).toBeTrue();
    expect(el('.js-iniciar').textContent).toContain('Iniciar');
    expect(el('.js-iniciar').getAttribute('aria-describedby')).toBe('motivo-iniciar');
    expect(el('#motivo-iniciar').textContent).toContain('detenla para iniciar otra');
    // el contador no es una región viva (evita anuncios cada 3 s)
    expect(el('.activo').getAttribute('role')).toBeNull();
  });

  it('valida el formulario al enviar: no llama al backend, marca aria-invalid y muestra el error junto al campo', fakeAsync(() => {
    component.eventosPorSegundo = 900; // supera maxEventosPorSegundo (500)
    component.duracionSegundos = 0;
    fixture.detectChanges();
    flushMicrotasks(); // ngModel escribe el valor en el control de forma asíncrona
    fixture.detectChanges();
    el('form.sim').dispatchEvent(new Event('submit'));
    fixture.detectChanges();
    http.expectNone(r => r.url === `${BASE}/simulador/iniciar`);
    expect(notif.seguir).not.toHaveBeenCalled();
    const eps = el('#sim-eps');
    expect(eps.getAttribute('aria-invalid')).toBe('true');
    expect(eps.getAttribute('aria-describedby')).toBe('eps-hint eps-error');
    expect(el('#eps-error').textContent).toContain('entre 1 y 500');
    expect(el('#dur-error').textContent).toContain('entre 1 y 3600');
    expect(el('#motivo-corregir').textContent).toContain('Corrige los campos marcados');
    expect(el('.js-iniciar').getAttribute('aria-describedby')).toBe('motivo-corregir');
    flushMicrotasks();
  }));

  it('explica por qué Detener está deshabilitado', () => {
    fixture.detectChanges();
    const detener = el('.js-detener');
    expect(detener.hasAttribute('disabled')).toBeTrue();
    expect(detener.getAttribute('aria-describedby')).toBe('motivo-detener');
    expect(el('#motivo-detener').textContent).toContain('No hay ninguna simulación en curso');
  });

  it('pide confirmación (peligro) antes de enviar un mensaje inválido y avisa en lenguaje humano', () => {
    component.tipoInvalido = 'validacion';
    component.enviarInvalido();
    expect(confirmacion.confirmar).toHaveBeenCalledWith(jasmine.objectContaining({
      titulo: 'Enviar mensaje inválido', textoConfirmar: 'Enviar', peligro: true }));
    const req = http.expectOne(r => r.url === `${BASE}/simulador/invalido`);
    expect(req.request.params.get('tipo')).toBe('validacion');
    req.flush({ tipo: 'validacion', topico: 'areasverdes.reportes.eventos', key: null, contenido: '{}',
      topicoDltEsperado: 'areasverdes.reportes.eventos-dlt', mensaje: 'Irá a la DLT' });
    fixture.detectChanges();
    expect(notif.exito).toHaveBeenCalledWith('Mensaje de prueba enviado',
      'Aparecerá en "Últimos mensajes rechazados" en unos segundos (Sin campos obligatorios).', { id: 1 });
    expect(el('details.tecnico').textContent).toContain('areasverdes.reportes.eventos-dlt');
  });

  it('no envía el mensaje inválido si se cancela la confirmación', () => {
    confirmacion.confirmar.and.returnValue(of(false));
    component.enviarInvalido();
    http.expectNone(r => r.url === `${BASE}/simulador/invalido`);
    expect(component.procesando()).toBeFalse();
  });

  it('detiene la simulación tras confirmar y da el balance; los errores van por errorHttp', () => {
    component.simulador.set(estado({ activo: true }));
    component.detenerSimulador();
    expect(confirmacion.confirmar).toHaveBeenCalledWith(jasmine.objectContaining({ titulo: 'Detener simulación', textoConfirmar: 'Detener' }));
    http.expectOne(r => r.url === `${BASE}/simulador/detener`).flush(estado({ activo: false, eventosEnviados: 345 }));
    expect(notif.exito).toHaveBeenCalledWith('Simulación detenida', 'Se enviaron 345 eventos.', { id: 1 });
    expect(component.simulador()?.activo).toBeFalse();

    component.simulador.set(estado({ activo: true }));
    component.detenerSimulador();
    http.expectOne(r => r.url === `${BASE}/simulador/detener`).flush(
      { status: 503, message: 'caído' }, { status: 503, statusText: 'Service Unavailable' });
    expect(notif.errorHttp).toHaveBeenCalledWith('No se pudo detener la simulación', jasmine.anything(), 'el servicio de métricas', { id: 1 });
    expect(component.procesando()).toBeFalse();
  });

  it('tolera un fallo puntual del sondeo y solo avisa en las transiciones', () => {
    component.registrarSondeo(estado());
    component.registrarSondeo(null, { status: 0 });
    expect(component.simuladorDisponible()).toBeTrue();
    component.registrarSondeo(null, { status: 0 });
    component.registrarSondeo(null, { status: 0 });
    expect(component.simuladorDisponible()).toBeFalse();
    expect(notif.advertencia).toHaveBeenCalledOnceWith('El simulador no responde', 'Seguimos reintentando cada pocos segundos.');
    fixture.detectChanges();
    // el formulario sigue visible, pero deshabilitado con motivo
    expect(el('form.sim')).not.toBeNull();
    const fs = el('form.sim fieldset') as HTMLFieldSetElement;
    expect(fs.disabled).toBeTrue();
    expect(fs.getAttribute('aria-describedby')).toBe('motivo-no-disponible');
    expect(el('#motivo-no-disponible').textContent).toContain('Seguimos reintentando automáticamente');

    component.registrarSondeo(estado());
    expect(component.simuladorDisponible()).toBeTrue();
    expect(notif.exito).toHaveBeenCalledOnceWith('El simulador volvió a estar disponible');
  });

  it('distingue simulador deshabilitado (404/503) de servicio caído', () => {
    component.registrarSondeo(null, { status: 404 });
    component.registrarSondeo(null, { status: 404 });
    fixture.detectChanges();
    expect(component.causaNoDisponible()).toBe('deshabilitado');
    expect(el('#motivo-no-disponible').textContent).toContain('deshabilitado');
    expect(notif.advertencia).not.toHaveBeenCalled(); // nunca estuvo disponible: sin toast, solo el aviso en línea
  });

  it('avisa cuando la simulación termina sola, pero ignora respuestas viejas del sondeo', () => {
    component.registrarSondeo(estado({ activo: true, eventosEnviados: 50 }));
    component.registrarSondeo(estado({ activo: false, eventosEnviados: 600 }));
    expect(notif.info).toHaveBeenCalledOnceWith('Simulación finalizada', 'Se enviaron 600 eventos.');

    // Mientras se detiene localmente, un sondeo que llega con activo=false no es un "fin" espontáneo.
    notif.info.calls.reset();
    component.registrarSondeo(estado({ activo: true }));
    component.detenerSimulador();
    component.registrarSondeo(estado({ activo: false }));
    expect(notif.info).not.toHaveBeenCalled();
    http.expectOne(r => r.url === `${BASE}/simulador/detener`).flush(estado({ activo: false, eventosEnviados: 10 }));
    // y una respuesta pedida antes de la acción local se descarta
    component.registrarSondeo(estado({ activo: true }), null, 0);
    expect(component.simulador()?.activo).toBeFalse();
  });

  it('avisa al restablecer la conexión y explica el modo de actualización periódica', () => {
    component.registrarModo('desconectado');
    component.registrarModo('polling');
    fixture.detectChanges();
    expect(notif.exito).toHaveBeenCalledWith('Conexión restablecida', jasmine.stringContaining('cada 2 s'), { anunciar: false });
    expect(el('.conexion').textContent).toContain('Actualizando cada 2 s');
    expect(el('.conexion').getAttribute('title')).toContain('modo en vivo no está disponible');
    notif.exito.calls.reset();
    component.registrarModo('en-vivo');
    expect(notif.exito).not.toHaveBeenCalled();
  });

  it('muestra placeholders y aria-busy hasta recibir el primer resumen', () => {
    expect(el('.kpis').getAttribute('aria-busy')).toBe('true');
    expect(el('.kpis').textContent).toContain('Cargando indicadores…');
    expect(fixture.nativeElement.querySelectorAll('.kpi strong.esq').length).toBe(6);
    component.aplicar(resumen(5));
    fixture.detectChanges();
    expect(el('.kpis').getAttribute('aria-busy')).toBe('false');
    expect(fixture.nativeElement.querySelectorAll('.esq').length).toBe(0);
  });

  it('el estado vacío por área orienta y lleva el foco al simulador', () => {
    const vacio = el('.table-wrap .empty');
    expect(vacio.textContent).toContain('generar datos de prueba con el simulador');
    (vacio.querySelector('button') as HTMLButtonElement).click();
    expect(document.activeElement).toBe(el('#simulador-titulo'));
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
