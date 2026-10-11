import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { MensajeriaPanelComponent } from './mensajeria-panel.component';
import { MensajeDlq } from '../../../core/models/mensajeria.model';

const outboxVacio = (url: string) => ({
  servicio: url.includes(':8082') ? 'ms-areas' : 'ms-reportes',
  conteo: { PENDIENTE: 0, ENVIADO: 0, FALLIDO: 0 }, pendientesAntiguos: 0, pendientesYFallidos: [], ultimos: []
});

describe('MensajeriaPanelComponent', () => {
  let component: MensajeriaPanelComponent;
  let fixture: ComponentFixture<MensajeriaPanelComponent>;
  let http: HttpTestingController;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [MensajeriaPanelComponent],
      providers: [provideHttpClient(), provideHttpClientTesting()]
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
