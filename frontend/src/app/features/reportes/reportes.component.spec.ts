import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { MsalService } from '@azure/msal-angular';

import { ReportesComponent } from './reportes.component';

describe('ReportesComponent', () => {
  let component: ReportesComponent;
  let fixture: ComponentFixture<ReportesComponent>;

  beforeEach(async () => {
    const msalServiceStub = {
      instance: {
        getActiveAccount: () => null,
        getAllAccounts: () => []
      }
    };

    await TestBed.configureTestingModule({
      imports: [ReportesComponent],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: MsalService, useValue: msalServiceStub }
      ]
    })
    .compileComponents();

    fixture = TestBed.createComponent(ReportesComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('asigna un ícono a cada categoría', () => {
    expect(component.iconoCategoria('BASURA')).toBe('trash-bag');
    expect(component.iconoCategoria('PODA')).toBe('scissors');
    expect(component.iconoCategoria('ILUMINACION')).toBe('lightbulb');
    expect(component.iconoCategoria('JUEGOS_DANADOS')).toBe('puzzle');
    expect(component.iconoCategoria('OTRO')).toBe('more-horizontal');
  });

  it('muestra un estado vacío amable sin emojis cuando no hay reportes', () => {
    component.cargando = false;
    component.reportes = [];
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('.vacio')?.textContent).toContain('Todavía no hay reportes registrados.');
    expect(el.textContent ?? '').not.toMatch(/\p{Extended_Pictographic}/u);
  });

  it('muestra la tabla con badge de estado cuando hay reportes', () => {
    component.cargando = false;
    component.reportes = [{
      id: 1, areaVerdeId: 2, areaVerdeNombre: 'Plaza Central', ciudadanoNombre: 'Ana', ciudadanoEmail: 'a@demo.cl',
      descripcion: 'Basurero lleno', categoria: 'BASURA', estado: 'PENDIENTE', fechaCreacion: '', creadoPor: '', mantenimientoId: null
    } as any];
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('table caption')).toBeTruthy();
    expect(el.querySelector('.badge.badge-pendiente')?.textContent).toContain('Pendiente');
  });
});
