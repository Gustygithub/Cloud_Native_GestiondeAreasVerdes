import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { MensajeriaPanelComponent } from './mensajeria-panel.component';
import { MensajeDlq } from '../../../core/models/mensajeria.model';
import { MensajeriaService } from '../../../core/services/mensajeria.service';
import { ConfirmacionService, NotificacionesService } from '../../../shared/feedback';
import { crearConfirmacionFalsa, crearNotificacionesFalso } from '../../../shared/feedback/feedback.testing';
import { of, throwError } from 'rxjs';

const feedbackFalso = () => [
  { provide: NotificacionesService, useValue: crearNotificacionesFalso() },
  { provide: ConfirmacionService, useValue: crearConfirmacionFalsa() }
];

const outboxVacio = (url: string) => ({
  servicio: url.includes(':8082') ? 'ms-areas' : 'ms-reportes',
  conteo: { PENDIENTE: 0, ENVIADO: 0, FALLIDO: 0 }, pendientesAntiguos: 0, pendientesYFallidos: [], ultimos: [],
  ultimosEnviados: [] as unknown[]
});

describe('MensajeriaPanelComponent', () => {
  let component: MensajeriaPanelComponent;
  let fixture: ComponentFixture<MensajeriaPanelComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [MensajeriaPanelComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), ...feedbackFalso()]
    }).compileComponents();

    fixture = TestBed.createComponent(MensajeriaPanelComponent);
    component = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('oculta el toggle de simulación si el endpoint no existe (perfil prod)', () => {
    http.expectOne(r => r.url.endsWith('/dlq/simular-falla')).flush('', { status: 404, statusText: 'Not Found' });
    expect(component.simulacionDisponible).toBeFalse();
  });

  it('pide el estado y el conteo antes que la lista, y habilita los botones si la lista tiene mensajes', () => {
    // Al iniciar solo salen estado y conteo (y la simulación): la lista todavía no.
    http.expectOne(r => r.url.endsWith('/dlq/simular-falla')).flush({ activo: false });
    http.expectNone(r => r.url.endsWith('/admin/dlq') && r.method === 'GET');
    http.expectOne(r => r.url.endsWith('/mensajeria/estado'))
      .flush({ revisadoEn: null, brokerDisponible: true, colas: [], alertas: [] });
    http.expectOne(r => r.url.endsWith('/dlq/count')).flush({ cola: 'areas.mantenimiento.dlq', mensajes: 0 });

    // Recién ahora se pide la lista. Aunque el conteo haya dado 0, la lista trae 1 mensaje.
    http.expectOne(r => r.url.endsWith('/admin/dlq') && r.method === 'GET').flush([{
      messageId: null, contentType: 'application/json', body: { mantenimientoId: 1, estado: 'PROGRAMADO', reporteIds: [1] },
      exchangeOriginal: 'areas.mantenimiento.exchange', routingKeyOriginal: 'mantenimiento.programado',
      xDeath: [{ queue: 'reportes.mantenimiento.queue', reason: 'rejected', count: 1, time: null,
                 exchange: 'areas.mantenimiento.exchange', routingKeys: ['mantenimiento.programado'] }]
    }]);

    expect(component.cantidadDlq).toBe(1);
    expect(component.hayMensajesDlq).toBeTrue();
    http.match(r => r.url.endsWith('/admin/outbox')).forEach(req => req.flush(outboxVacio(req.request.url)));
    http.verify();
  });

  it('muestra pendientes y fallidos del outbox de ambos servicios y marca el que no responde', () => {
    const evento = (id: number, estado: 'PENDIENTE' | 'FALLIDO', creadoEn: string) => ({
      id, exchange: 'areas.mantenimiento.exchange', routingKey: 'mantenimiento.programado', agregado: 'mantenimiento:' + id,
      estado, intentos: estado === 'FALLIDO' ? 10 : 1, ultimoError: 'return 312 NO_ROUTE', creadoEn, enviadoEn: null, proximoIntentoEn: null
    });
    http.expectOne(r => r.url === 'http://localhost:8082/api/admin/outbox').flush({
      servicio: 'ms-areas', conteo: { PENDIENTE: 1, ENVIADO: 4, FALLIDO: 1 }, pendientesAntiguos: 0,
      pendientesYFallidos: [evento(7, 'FALLIDO', '2026-10-11T10:00:00Z'), evento(9, 'PENDIENTE', '2026-10-11T10:05:00Z')],
      ultimos: []
    });
    http.expectOne(r => r.url === 'http://localhost:8081/api/admin/outbox').flush('', { status: 503, statusText: 'Service Unavailable' });

    expect(component.eventosOutbox.map(e => e.id)).toEqual([7, 9]);
    expect(component.totalFallidosOutbox).toBe(1);
    expect(component.outboxes.find(o => o.servicio === 'ms-reportes')?.resumen).toBeNull();
  });

  it('resume un evento de mantenimiento y suma los intentos de x-death', () => {
    const m: MensajeDlq = {
      messageId: null, contentType: 'application/json',
      body: { mantenimientoId: 9, estado: 'COMPLETADO', reporteIds: [1, 2] },
      exchangeOriginal: 'areas.mantenimiento.exchange', routingKeyOriginal: 'mantenimiento.completado',
      xDeath: [{ queue: 'reportes.mantenimiento.queue', reason: 'expired', count: 2, time: null,
                 exchange: 'areas.mantenimiento.exchange', routingKeys: ['mantenimiento.completado'] }]
    };
    expect(component.resumen(m)).toBe('Mantenimiento #9 · COMPLETADO · reportes 1, 2');
    expect(component.motivo(m)).toBe('Expirado (TTL)');
    expect(component.intentos(m)).toBe(2);
  });
});

describe('MensajeriaPanelComponent · auto-actualizar y Outbox', () => {
  let http: HttpTestingController;

  const esEstado = (r: { url: string }) => r.url.endsWith('/mensajeria/estado');
  const esConteo = (r: { url: string }) => r.url.endsWith('/dlq/count');
  const esLista = (r: { url: string; method: string }) => r.url.endsWith('/admin/dlq') && r.method === 'GET';
  const esOutbox = (r: { url: string }) => r.url.endsWith('/admin/outbox');

  const enviado = (id: number, enviadoEn: string) => ({
    id, exchange: 'reportes.events', routingKey: 'reporte.creado.poda', agregado: 'reporte:' + id, estado: 'ENVIADO',
    intentos: 0, ultimoError: null, creadoEn: enviadoEn, enviadoEn, proximoIntentoEn: null
  });

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [MensajeriaPanelComponent],
      providers: [provideHttpClient(), provideHttpClientTesting(), ...feedbackFalso()]
    }).compileComponents();
    http = TestBed.inject(HttpTestingController);
  });

  /** Simula la visibilidad de la pestaña (document.visibilityState). */
  let visibilidad: DocumentVisibilityState = 'visible';
  beforeEach(() => {
    visibilidad = 'visible';
    Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => visibilidad });
  });
  afterEach(() => delete (document as unknown as { visibilityState?: unknown }).visibilityState);

  function cambiarVisibilidad(estado: DocumentVisibilityState): void {
    visibilidad = estado;
    document.dispatchEvent(new Event('visibilitychange'));
  }

  /** Responde un ciclo completo: estado + conteo → lista de la DLQ, y el outbox de ambos servicios. */
  function responderCiclo(outbox: (url: string) => object = outboxVacio, mensajesEnDlq = 0): void {
    http.match(esEstado).forEach(r => r.flush({ revisadoEn: null, brokerDisponible: true, colas: [], alertas: [] }));
    http.match(esConteo).forEach(r => r.flush({ cola: 'areas.mantenimiento.dlq', mensajes: mensajesEnDlq }));
    http.match(esLista).forEach(r => r.flush([]));
    http.match(esOutbox).forEach(r => r.flush(outbox(r.request.url)));
  }

  function crear(): ComponentFixture<MensajeriaPanelComponent> {
    const f = TestBed.createComponent(MensajeriaPanelComponent);
    f.detectChanges();
    http.match(r => r.url.endsWith('/dlq/simular-falla')).forEach(r => r.flush({ activo: false }));
    responderCiclo();
    return f;
  }

  it('refresca cada 5 s, no solapa pedidos en curso, respeta el interruptor y se detiene al destruir', fakeAsync(() => {
    const f = crear();
    expect(f.componentInstance.autoActualizar).toBeTrue();

    // 1.er tick: nuevo ciclo. Se deja el estado SIN responder (pedido en curso).
    tick(5000);
    const estadoEnCurso = http.match(esEstado);
    expect(estadoEnCurso.length).toBe(1);
    http.match(esOutbox).forEach(r => r.flush(outboxVacio(r.request.url)));

    // 2.º tick con el ciclo anterior todavía en curso: no sale ningún pedido nuevo.
    tick(5000);
    http.expectNone(esEstado);
    http.expectNone(esOutbox);

    // Se completa el ciclo pendiente.
    estadoEnCurso.forEach(r => r.flush({ revisadoEn: null, brokerDisponible: true, colas: [], alertas: [] }));
    responderCiclo();

    // Interruptor apagado: no refresca.
    f.componentInstance.toggleAutoActualizar();
    tick(15000);
    http.expectNone(esEstado);

    // Encendido de nuevo: refresca en el siguiente tick.
    f.componentInstance.toggleAutoActualizar();
    tick(5000);
    responderCiclo();

    // Al salir del componente se detiene.
    f.destroy();
    tick(20000);
    http.expectNone(esEstado);
    http.expectNone(esOutbox);
    http.verify();
  }));

  it('en el auto-refresco solo inspecciona la DLQ si el conteo es mayor que 0; la carga manual lista siempre', fakeAsync(() => {
    const f = crear(); // la carga inicial es manual: ya listó la DLQ aunque el conteo era 0

    // Auto-refresco con conteo 0: no se pide la lista.
    tick(5000);
    http.match(esEstado).forEach(r => r.flush({ revisadoEn: null, brokerDisponible: true, colas: [], alertas: [] }));
    http.match(esConteo).forEach(r => r.flush({ cola: 'areas.mantenimiento.dlq', mensajes: 0 }));
    http.expectNone(esLista);
    responderCiclo();
    expect(f.componentInstance.mensajesDlq).toEqual([]);

    // Auto-refresco con conteo 2: sí se pide la lista.
    tick(5000);
    http.match(esEstado).forEach(r => r.flush({ revisadoEn: null, brokerDisponible: true, colas: [], alertas: [] }));
    http.match(esConteo).forEach(r => r.flush({ cola: 'areas.mantenimiento.dlq', mensajes: 2 }));
    const listas = http.match(esLista);
    expect(listas.length).toBe(1);
    listas.forEach(r => r.flush([]));
    responderCiclo();

    // Botón Actualizar con conteo 0: lista igual.
    f.componentInstance.actualizar();
    http.match(esEstado).forEach(r => r.flush({ revisadoEn: null, brokerDisponible: true, colas: [], alertas: [] }));
    http.match(esConteo).forEach(r => r.flush({ cola: 'areas.mantenimiento.dlq', mensajes: 0 }));
    const listasManual = http.match(esLista);
    expect(listasManual.length).toBe(1);
    listasManual.forEach(r => r.flush([]));
    responderCiclo();

    f.destroy();
  }));

  it('con la pestaña oculta no refresca y al volver carga de inmediato', fakeAsync(() => {
    const f = crear();

    cambiarVisibilidad('hidden');
    tick(20000); // 4 ticks con la pestaña oculta
    http.expectNone(esEstado);
    http.expectNone(esOutbox);

    cambiarVisibilidad('visible');
    tick(0); // sin esperar el siguiente tick
    expect(http.match(esEstado).length).toBe(1);
    expect(http.match(esOutbox).length).toBe(2);

    f.destroy();
  }));

  it('al volver a la pestaña con el auto-refresco apagado no carga nada', fakeAsync(() => {
    const f = crear();
    f.componentInstance.toggleAutoActualizar();

    cambiarVisibilidad('hidden');
    cambiarVisibilidad('visible');
    tick(10000);
    // http.expectNone no cuenta como expectativa de Jasmine: se comprueba con match().
    expect(http.match(esEstado).length).toBe(0);

    f.destroy();
  }));

  it('muestra los últimos 5 enviados de ambos servicios con su hora y la última actualización', fakeAsync(() => {
    const f = TestBed.createComponent(MensajeriaPanelComponent);
    f.detectChanges();
    http.match(r => r.url.endsWith('/dlq/simular-falla')).forEach(r => r.flush({ activo: false }));
    responderCiclo(url => ({
      ...outboxVacio(url),
      ultimosEnviados: url.includes(':8082')
        ? [enviado(1, '2026-10-12T10:00:01Z'), enviado(2, '2026-10-12T10:00:03Z'), enviado(3, '2026-10-12T10:00:05Z')]
        : [enviado(4, '2026-10-12T10:00:02Z'), enviado(5, '2026-10-12T10:00:04Z'), enviado(6, '2026-10-12T10:00:06Z')]
    }));
    f.detectChanges();
    const c = f.componentInstance;

    expect(c.enviadosRecientes.map(e => e.id)).toEqual([6, 3, 5, 2, 4]); // 5 más recientes, por enviadoEn
    expect(c.filasOutbox.every(e => e.estado === 'ENVIADO')).toBeTrue();
    expect(c.ultimaActualizacionOutbox).not.toBeNull();
    const texto = (f.nativeElement as HTMLElement).textContent ?? '';
    expect(texto).toContain('Última actualización:');
    expect(texto).toContain('Sin pendientes ni fallidos');
    expect(texto).not.toContain('Sin eventos recientes');
    f.destroy();
  }));

  it('con el outbox vacío dice que está todo al día', fakeAsync(() => {
    const f = crear();
    f.detectChanges();

    expect((f.nativeElement as HTMLElement).textContent).toContain('Todo al día: no hay eventos pendientes ni fallidos.');
    f.destroy();
  }));
});

describe('MensajeriaPanelComponent · retroalimentación de acciones', () => {
  let fixture: ComponentFixture<MensajeriaPanelComponent>;
  let c: MensajeriaPanelComponent;
  let notif: jasmine.SpyObj<NotificacionesService>;
  let confirmacion: jasmine.SpyObj<ConfirmacionService>;
  let api: jasmine.SpyObj<MensajeriaService>;

  const resumen = (servicio: 'ms-areas' | 'ms-reportes', fallidos: number) => ({
    servicio, conteo: { PENDIENTE: 0, ENVIADO: 0, FALLIDO: fallidos }, pendientesAntiguos: 0,
    pendientesYFallidos: [], ultimos: [], ultimosEnviados: []
  });

  async function crear(respuesta = true): Promise<void> {
    notif = crearNotificacionesFalso();
    confirmacion = crearConfirmacionFalsa(respuesta);
    api = jasmine.createSpyObj<MensajeriaService>('MensajeriaService',
      ['estado', 'contarDlq', 'listarDlq', 'outbox', 'estadoSimulacion', 'reprocesar', 'purgar', 'reintentarFallidosOutbox', 'simularFalla']);
    api.estado.and.returnValue(of({ revisadoEn: null, brokerDisponible: true, colas: [], alertas: [] }) as never);
    api.contarDlq.and.returnValue(of({ cola: 'dlq', mensajes: 3 }));
    api.listarDlq.and.returnValue(of([]));
    api.outbox.and.callFake((s) => of(resumen(s, 1)) as never);
    api.estadoSimulacion.and.returnValue(of({ activo: false }));

    await TestBed.configureTestingModule({
      imports: [MensajeriaPanelComponent],
      providers: [
        { provide: MensajeriaService, useValue: api },
        { provide: NotificacionesService, useValue: notif },
        { provide: ConfirmacionService, useValue: confirmacion }
      ]
    }).compileComponents();
    fixture = TestBed.createComponent(MensajeriaPanelComponent);
    c = fixture.componentInstance;
    c.autoActualizar = false;
    fixture.detectChanges();
  }

  afterEach(() => fixture?.destroy());

  it('purgar usa el diálogo de confirmación (no window.confirm) y avisa con un toast', async () => {
    const nativo = spyOn(window, 'confirm');
    await crear();
    api.purgar.and.returnValue(of({ eliminados: 3 }));
    c.purgar();
    expect(nativo).not.toHaveBeenCalled();
    expect(confirmacion.confirmar).toHaveBeenCalledWith(jasmine.objectContaining({ titulo: 'Purgar la DLQ', peligro: true }));
    expect(api.purgar).toHaveBeenCalled();
    const mensajes = notif.seguir.calls.mostRecent().args[0];
    expect((mensajes.exito as (r: { eliminados: number }) => string)({ eliminados: 3 })).toBe('3 mensaje(s) eliminado(s) de la DLQ');
    expect(c.ocupado).toBeFalse();
  });

  it('si se cancela la purga no se llama al backend', async () => {
    await crear(false);
    c.purgar();
    expect(api.purgar).not.toHaveBeenCalled();
  });

  it('reprocesar confirma, avisa la falla simulada activa y usa advertencia si quedan omitidos', async () => {
    await crear();
    c.simulacionActiva = true;
    api.reprocesar.and.returnValue(of({ reprocesados: 2, omitidos: 1 }));
    c.reprocesarTodos();
    expect(confirmacion.confirmar.calls.mostRecent().args[0].mensaje).toContain('La falla simulada está ACTIVA');
    expect(notif.advertencia).toHaveBeenCalledWith('Reproceso parcial', jasmine.stringContaining('1 siguen en la DLQ'), jasmine.anything());
    expect(c.accion).toBeNull();
  });

  it('reintentar fallidos informa reintento parcial si un servicio no responde', async () => {
    await crear();
    api.reintentarFallidosOutbox.and.callFake((s) => s === 'ms-reportes' ? throwError(() => ({ status: 0 })) : of({ reintentados: 2 }));
    c.reintentarFallidosOutbox();
    expect(notif.advertencia).toHaveBeenCalledWith('Reintento parcial', '2 evento(s) reintentado(s); ms-reportes no respondió.');
    expect(notif.exito).not.toHaveBeenCalled();
  });

  it('reintentar fallidos informa error si ningún servicio responde', async () => {
    await crear();
    api.reintentarFallidosOutbox.and.returnValue(throwError(() => ({ status: 0 })));
    c.reintentarFallidosOutbox();
    expect(notif.error).toHaveBeenCalled();
  });

  it('al cancelar la simulación de falla el interruptor vuelve a su estado', async () => {
    await crear(false);
    const input = document.createElement('input');
    input.type = 'checkbox';
    input.checked = true; // el usuario lo marcó
    c.toggleSimulacion({ target: input } as unknown as Event);
    expect(api.simularFalla).not.toHaveBeenCalled();
    expect(input.checked).toBeFalse();
  });

  it('si falla el cambio de simulación avisa el error y re-sincroniza el interruptor', async () => {
    await crear();
    api.simularFalla.and.returnValue(throwError(() => ({ status: 503, error: { message: 'RabbitMQ caído' } })));
    const input = document.createElement('input');
    input.type = 'checkbox';
    input.checked = true;
    c.toggleSimulacion({ target: input } as unknown as Event);
    expect(notif.error).toHaveBeenCalledWith('No se pudo cambiar la simulación de falla', 'RabbitMQ caído');
    expect(input.checked).toBeFalse();
    expect(c.togglingSimulacion).toBeFalse();
  });

  it('muestra el motivo de los botones deshabilitados de la DLQ', async () => {
    await crear();
    api.contarDlq.and.returnValue(of({ cola: 'dlq', mensajes: 0 }));
    c.actualizar();
    fixture.detectChanges();
    const motivo = (fixture.nativeElement as HTMLElement).querySelector('#motivo-dlq');
    expect(motivo?.textContent).toContain('La DLQ está vacía');
    const purgar = Array.from((fixture.nativeElement as HTMLElement).querySelectorAll('button')).find(b => b.textContent?.includes('Purgar'))!;
    expect(purgar.getAttribute('aria-describedby')).toBe('motivo-dlq');
  });
});
