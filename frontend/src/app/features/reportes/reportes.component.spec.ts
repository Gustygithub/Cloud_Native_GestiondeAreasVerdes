import { ComponentFixture, TestBed, fakeAsync, tick } from '@angular/core/testing';
import { HttpErrorResponse } from '@angular/common/http';
import { Subject, of, throwError } from 'rxjs';

import { ReportesComponent, mensajeHumano } from './reportes.component';
import { AuthService } from '../../core/services/auth.service';
import { ReporteService } from '../../core/services/reporte.service';
import { AreaVerdeService } from '../../core/services/area-verde.service';
import { ReporteResponse } from '../../core/models/reporte.model';
import { ConfirmacionService, NotificacionesService } from '../../shared/feedback';
import { crearConfirmacionFalsa, crearNotificacionesFalso } from '../../shared/feedback/feedback.testing';

function reporte(parcial: Partial<ReporteResponse> = {}): ReporteResponse {
  return {
    id: 1, areaVerdeId: 2, areaVerdeNombre: 'Plaza Central', ciudadanoNombre: 'Ana', ciudadanoEmail: 'a@demo.cl',
    descripcion: 'Basurero lleno', categoria: 'BASURA', estado: 'PENDIENTE', fechaCreacion: '', creadoPor: '', mantenimientoId: null,
    ...parcial
  } as ReporteResponse;
}

const AREA = { id: 2, nombre: 'Plaza Central', ubicacion: 'Centro' } as any;

describe('ReportesComponent', () => {
  let component: ReportesComponent;
  let fixture: ComponentFixture<ReportesComponent>;
  let roles: string[];
  let reporteService: jasmine.SpyObj<ReporteService>;
  let areaService: jasmine.SpyObj<AreaVerdeService>;
  let notif: jasmine.SpyObj<NotificacionesService>;
  let confirmacion: jasmine.SpyObj<ConfirmacionService>;
  const el = () => fixture.nativeElement as HTMLElement;

  async function montar(opciones: { roles?: string[]; confirmar?: boolean } = {}) {
    roles = opciones.roles ?? ['Ciudadano'];
    reporteService = jasmine.createSpyObj<ReporteService>('ReporteService', ['crear', 'misReportes', 'listarTodos', 'actualizarEstado']);
    reporteService.misReportes.and.returnValue(of([]));
    reporteService.listarTodos.and.returnValue(of([]));
    areaService = jasmine.createSpyObj<AreaVerdeService>('AreaVerdeService', ['listar']);
    areaService.listar.and.returnValue(of([AREA]));
    notif = crearNotificacionesFalso();
    confirmacion = crearConfirmacionFalsa(opciones.confirmar ?? true);

    await TestBed.configureTestingModule({
      imports: [ReportesComponent],
      providers: [
        { provide: AuthService, useValue: { hasRole: (r: string) => roles.includes(r), email: 'a@demo.cl', displayName: 'Ana' } },
        { provide: ReporteService, useValue: reporteService },
        { provide: AreaVerdeService, useValue: areaService },
        { provide: NotificacionesService, useValue: notif },
        { provide: ConfirmacionService, useValue: confirmacion }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(ReportesComponent);
    component = fixture.componentInstance;
  }

  describe('como Ciudadano', () => {
    beforeEach(async () => {
      await montar();
    });

    it('should create', () => {
      fixture.detectChanges();
      expect(component).toBeTruthy();
    });

    it('asigna un ícono a cada categoría', () => {
      expect(component.iconoCategoria('BASURA')).toBe('trash-bag');
      expect(component.iconoCategoria('PODA')).toBe('scissors');
      expect(component.iconoCategoria('ILUMINACION')).toBe('lightbulb');
      expect(component.iconoCategoria('JUEGOS_DANADOS')).toBe('puzzle');
      expect(component.iconoCategoria('OTRO')).toBe('more-horizontal');
    });

    it('muestra un estado vacío sin emojis, sin role=status y con acción "Reportar un problema"', () => {
      fixture.detectChanges();
      const vacio = el().querySelector('.vacio')!;
      expect(vacio.textContent).toContain('Todavía no hay reportes registrados.');
      expect(vacio.getAttribute('role')).toBeNull();
      expect(vacio.querySelector('button')?.textContent).toContain('Reportar un problema');
      expect(el().textContent ?? '').not.toMatch(/\p{Extended_Pictographic}/u);
    });

    it('el botón del estado vacío lleva el foco al select de área', async () => {
      fixture.detectChanges();
      await fixture.whenStable();
      fixture.detectChanges();
      (el().querySelector('.vacio button') as HTMLButtonElement).click();
      expect(document.activeElement?.id).toBe('rep-area');
    });

    it('muestra la tabla con badge de estado cuando hay reportes', () => {
      reporteService.misReportes.and.returnValue(of([reporte()]));
      fixture.detectChanges();
      expect(el().querySelector('table caption')).toBeTruthy();
      expect(el().querySelector('.badge.badge-pendiente')?.textContent).toContain('Pendiente');
      expect(el().querySelector('.contador')?.textContent).toContain('1 reporte');
    });

    it('si falla la carga muestra el error con "Reintentar" (no el estado vacío) y oculta el contador', () => {
      reporteService.misReportes.and.returnValue(throwError(() => new HttpErrorResponse({ status: 0 })));
      fixture.detectChanges();
      expect(el().textContent).toContain('No pudimos cargar tus reportes.');
      expect(el().textContent).toContain('No hay conexión');
      expect(el().textContent).not.toContain('Todavía no hay reportes');
      expect(el().querySelector('.contador')).toBeNull();
      // El error ya se ve en línea con su "Reintentar": no se duplica en un toast.
      expect(notif.error).not.toHaveBeenCalled();

      reporteService.misReportes.and.returnValue(of([reporte()]));
      (el().querySelector('.error-carga button') as HTMLButtonElement).click();
      fixture.detectChanges();
      expect(el().querySelector('table')).toBeTruthy();
      expect(notif.cerrar).toHaveBeenCalledWith('error-reportes');
    });

    it('si falla una recarga con reportes en pantalla avisa con un toast de id fijo y no lanza cargas en paralelo', () => {
      reporteService.misReportes.and.returnValue(of([reporte()]));
      fixture.detectChanges();
      const pendiente = new Subject<ReporteResponse[]>();
      reporteService.misReportes.and.returnValue(pendiente.asObservable());
      component.cargarReportes();
      component.cargarReportes();
      expect(reporteService.misReportes).toHaveBeenCalledTimes(2);

      pendiente.error(new HttpErrorResponse({ status: 0 }));
      fixture.detectChanges();
      expect(el().querySelector('table')).toBeTruthy();
      expect(notif.error).toHaveBeenCalledWith('No pudimos actualizar los reportes', jasmine.any(String),
        jasmine.objectContaining({ id: 'error-reportes', accion: jasmine.objectContaining({ etiqueta: 'Reintentar' }) }));
    });

    it('si fallan las áreas deshabilita el envío con un motivo enlazado por aria-describedby', fakeAsync(() => {
      areaService.listar.and.returnValue(throwError(() => new HttpErrorResponse({ status: 503 })));
      fixture.detectChanges();
      tick();
      fixture.detectChanges();
      const boton = el().querySelector('button[type="submit"]') as HTMLButtonElement;
      expect(boton.disabled).toBeTrue();
      expect(boton.getAttribute('aria-describedby')).toBe('rep-area-motivo');
      expect(el().querySelector('#rep-area-motivo')?.textContent).toContain('No pudimos cargar las áreas verdes');
      expect((el().querySelector('#rep-area') as HTMLSelectElement).disabled).toBeTrue();
      // El motivo junto al campo ya ofrece "Reintentar": sin toast duplicado.
      expect(notif.error).not.toHaveBeenCalled();
    }));

    it('sin áreas habilitadas explica el motivo', fakeAsync(() => {
      areaService.listar.and.returnValue(of([]));
      fixture.detectChanges();
      tick();
      fixture.detectChanges();
      expect(el().querySelector('#rep-area-motivo')?.textContent).toContain('Aún no hay áreas verdes habilitadas.');
    }));

    it('una descripción con solo espacios es inválida, no se envía y enfoca el campo con el error en línea', fakeAsync(() => {
      fixture.detectChanges();
      tick();
      component.nuevaAreaVerdeId = 2;
      component.nuevaDescripcion = '   ';
      fixture.detectChanges();
      tick();
      (el().querySelector('form') as HTMLFormElement).dispatchEvent(new Event('submit'));
      fixture.detectChanges();
      expect(reporteService.crear).not.toHaveBeenCalled();
      expect(el().querySelector('#rep-desc-error')?.textContent).toContain('Describe el problema.');
      expect(document.activeElement?.id).toBe('rep-desc');
      // El error en línea (role="alert") ya se anuncia: no se suma un toast de advertencia.
      expect(notif.advertencia).not.toHaveBeenCalled();
    }));

    it('envía con "Enviando…", evita el doble envío, agrega la fila y devuelve el foco al área', fakeAsync(() => {
      const respuesta = new Subject<ReporteResponse>();
      reporteService.crear.and.returnValue(respuesta.asObservable());
      fixture.detectChanges();
      tick();
      component.nuevaAreaVerdeId = 2;
      component.nuevaDescripcion = '  Basurero lleno  ';
      component.crearReporte();
      component.crearReporte();
      fixture.detectChanges();
      expect(reporteService.crear).toHaveBeenCalledTimes(1);
      expect(reporteService.crear.calls.mostRecent().args[0].descripcion).toBe('Basurero lleno');
      const boton = el().querySelector('button[type="submit"]') as HTMLButtonElement;
      expect(boton.disabled).toBeTrue();
      expect(boton.getAttribute('aria-busy')).toBe('true');
      expect(boton.textContent).toContain('Enviando…');
      expect(notif.seguir).toHaveBeenCalledWith(jasmine.objectContaining({ cargando: 'Enviando tu reporte…' }));

      respuesta.next(reporte({ id: 7 }));
      respuesta.complete();
      fixture.detectChanges();
      tick();
      expect(component.enviando).toBeFalse();
      expect(component.reportes.map((r) => r.id)).toEqual([7]);
      expect(reporteService.misReportes).toHaveBeenCalledTimes(1);
      expect(document.activeElement?.id).toBe('rep-area');
    }));

    it('un 400 de descripción se muestra junto al campo', fakeAsync(() => {
      reporteService.crear.and.returnValue(throwError(() => new HttpErrorResponse({
        status: 400, error: { message: 'descripcion: no debe estar vacío' }
      })));
      fixture.detectChanges();
      tick();
      component.nuevaAreaVerdeId = 2;
      component.nuevaDescripcion = 'algo';
      component.crearReporte();
      fixture.detectChanges();
      expect(component.enviando).toBeFalse();
      expect(el().querySelector('#rep-desc-servidor')?.textContent).toContain('La descripción no es válida');
      expect(el().querySelector('#rep-desc')?.getAttribute('aria-describedby')).toContain('rep-desc-servidor');
    }));

    it('un 409 se explica junto al campo y el toast solo dice que no se envió', fakeAsync(() => {
      const error = new HttpErrorResponse({ status: 409, error: { message: 'El área está deshabilitada' } });
      reporteService.crear.and.returnValue(throwError(() => error));
      fixture.detectChanges();
      tick();
      component.nuevaAreaVerdeId = 2;
      component.nuevaDescripcion = 'algo';
      component.crearReporte();
      fixture.detectChanges();
      expect(el().querySelector('#rep-area-servidor')?.textContent).toContain('El área está deshabilitada');
      const textoError = notif.seguir.calls.mostRecent().args[0].error as (e: unknown) => string;
      expect(textoError(error)).toBe('No se pudo enviar el reporte');
      expect(textoError(new HttpErrorResponse({ status: 0 }))).toContain('No hay conexión');
    }));
  });

  describe('como Admin', () => {
    it('pide confirmación y actualiza solo la fila, sin recargar la lista', async () => {
      await montar({ roles: ['Admin'] });
      reporteService.listarTodos.and.returnValue(of([reporte(), reporte({ id: 2 })]));
      reporteService.actualizarEstado.and.returnValue(of(reporte({ estado: 'EN_REVISION' })));
      fixture.detectChanges();
      expect(areaService.listar).not.toHaveBeenCalled();

      component.cambiarEstado(component.reportes[0], 'EN_REVISION');
      expect(confirmacion.confirmar).toHaveBeenCalledWith(jasmine.objectContaining({
        titulo: 'Cambiar estado del reporte #1', textoConfirmar: 'Cambiar estado', peligro: false
      }));
      expect(reporteService.actualizarEstado).toHaveBeenCalledWith(1, 'EN_REVISION');
      expect(notif.seguir).toHaveBeenCalledWith(jasmine.objectContaining({ exito: 'Reporte #1 marcado como En revisión' }));
      expect(component.reportes[0].estado).toBe('EN_REVISION');
      expect(component.reportes[1].id).toBe(2);
      expect(reporteService.listarTodos).toHaveBeenCalledTimes(1);
      expect(component.actualizandoId).toBeNull();
    });

    it('mientras se guarda una fila deshabilita todos los selects y marca ocupada solo esa fila', async () => {
      await montar({ roles: ['Admin'] });
      reporteService.listarTodos.and.returnValue(of([reporte(), reporte({ id: 2 })]));
      fixture.detectChanges();
      component.actualizandoId = 1;
      fixture.detectChanges();
      await fixture.whenStable(); // ngModel aplica [disabled] en una microtarea
      fixture.detectChanges();
      const selects = Array.from(el().querySelectorAll<HTMLSelectElement>('tbody select'));
      expect(selects.length).toBe(2);
      expect(selects.every((s) => s.disabled)).toBeTrue();
      expect(selects.map((s) => s.getAttribute('aria-busy'))).toEqual(['true', 'false']);
    });

    it('marcar como Resuelto es una confirmación de peligro', async () => {
      await montar({ roles: ['Admin'], confirmar: false });
      fixture.detectChanges();
      component.cambiarEstado(reporte(), 'RESUELTO');
      expect(confirmacion.confirmar).toHaveBeenCalledWith(jasmine.objectContaining({ peligro: true }));
    });

    it('si se cancela no llama al servicio y revierte el select', async () => {
      await montar({ roles: ['Admin'], confirmar: false });
      fixture.detectChanges();
      const sel = document.createElement('select');
      ['PENDIENTE', 'RESUELTO'].forEach((v) => sel.add(new Option(v, v)));
      sel.value = 'RESUELTO';
      component.cambiarEstado(reporte(), 'RESUELTO', sel);
      expect(reporteService.actualizarEstado).not.toHaveBeenCalled();
      expect(sel.value).toBe('PENDIENTE');
    });

    it('si falla revierte el select y no cambia la fila', async () => {
      await montar({ roles: ['Admin'] });
      reporteService.listarTodos.and.returnValue(of([reporte()]));
      reporteService.actualizarEstado.and.returnValue(throwError(() => new HttpErrorResponse({ status: 403 })));
      fixture.detectChanges();
      const sel = document.createElement('select');
      ['PENDIENTE', 'EN_REVISION'].forEach((v) => sel.add(new Option(v, v)));
      sel.value = 'EN_REVISION';
      component.cambiarEstado(component.reportes[0], 'EN_REVISION', sel);
      expect(sel.value).toBe('PENDIENTE');
      expect(component.reportes[0].estado).toBe('PENDIENTE');
    });
  });

  describe('mensajeHumano', () => {
    const http = (status: number, error?: unknown) => new HttpErrorResponse({ status, error });
    it('traduce los status con tuteo y sin códigos técnicos', () => {
      expect(mensajeHumano(http(0), 'x')).toBe('No hay conexión. Revisa tu internet e inténtalo de nuevo.');
      expect(mensajeHumano(http(401), 'x')).toBe('Tu sesión expiró. Vuelve a iniciar sesión.');
      expect(mensajeHumano(http(403), 'x')).toBe('Tu cuenta no tiene permiso para esta acción.');
      expect(mensajeHumano(http(500), 'enviar tu reporte')).toBe('No pudimos enviar tu reporte. Inténtalo en unos minutos.');
      expect(mensajeHumano(http(409, { message: 'El área está deshabilitada' }), 'x')).toBe('El área está deshabilitada');
      expect(mensajeHumano(http(503), 'x')).not.toContain('Kafka');
    });
  });
});
