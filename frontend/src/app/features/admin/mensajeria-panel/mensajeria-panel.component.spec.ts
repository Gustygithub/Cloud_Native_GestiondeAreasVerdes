import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';

import { MensajeriaPanelComponent } from './mensajeria-panel.component';
import { MensajeDlq } from '../../../core/models/mensajeria.model';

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
