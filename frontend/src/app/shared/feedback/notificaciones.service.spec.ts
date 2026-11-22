import { LiveAnnouncer } from '@angular/cdk/a11y';
import { HttpErrorResponse } from '@angular/common/http';
import { TestBed, fakeAsync, flushMicrotasks } from '@angular/core/testing';
import { Subject, of, throwError } from 'rxjs';
import { NotificacionesService, TOAST } from './notificaciones.service';

describe('NotificacionesService', () => {
  let servicio: NotificacionesService;
  let motor: jasmine.SpyObj<Record<'success' | 'error' | 'info' | 'warning' | 'loading' | 'dismiss', (...a: unknown[]) => unknown>>;
  let anunciador: jasmine.SpyObj<LiveAnnouncer>;

  beforeEach(() => {
    motor = jasmine.createSpyObj('toast', ['success', 'error', 'info', 'warning', 'loading', 'dismiss']);
    motor.loading.and.returnValue('carga-1');
    motor.success.and.returnValue('t');
    motor.error.and.returnValue('t');
    anunciador = jasmine.createSpyObj<LiveAnnouncer>('LiveAnnouncer', ['announce']);
    anunciador.announce.and.returnValue(Promise.resolve());

    TestBed.configureTestingModule({
      providers: [
        { provide: TOAST, useValue: motor },
        { provide: LiveAnnouncer, useValue: anunciador }
      ]
    });
    servicio = TestBed.inject(NotificacionesService);
  });

  it('exito() muestra un toast de éxito con detalle y lo anuncia en modo polite', () => {
    servicio.exito('Reporte enviado', 'Te avisaremos cuando cambie de estado.');

    expect(motor.success).toHaveBeenCalledWith('Reporte enviado', jasmine.objectContaining({
      description: 'Te avisaremos cuando cambie de estado.',
      duration: 4000,
      important: false
    }));
    expect(anunciador.announce).toHaveBeenCalledWith('Reporte enviado. Te avisaremos cuando cambie de estado.', 'polite');
  });

  it('error() y advertencia() duran más y se anuncian en modo assertive', () => {
    servicio.error('No se pudo guardar');
    servicio.advertencia('Sin conexión');

    expect(motor.error).toHaveBeenCalledWith('No se pudo guardar', jasmine.objectContaining({ duration: 6000, important: true }));
    expect(motor.warning).toHaveBeenCalledWith('Sin conexión', jasmine.objectContaining({ duration: 6000, important: true }));
    expect(anunciador.announce).toHaveBeenCalledWith('No se pudo guardar', 'assertive');
    expect(anunciador.announce).toHaveBeenCalledWith('Sin conexión', 'assertive');
  });

  it('info() respeta duración, acción y anunciar:false', () => {
    const alHacer = jasmine.createSpy('alHacer');
    servicio.info('Hay datos nuevos', undefined, { duracion: 3000, anunciar: false, accion: { etiqueta: 'Ver', alHacer } });

    const opciones = motor.info.calls.mostRecent().args[1] as { duration: number; action: { label: string; onClick: () => void } };
    expect(opciones.duration).toBe(3000);
    expect(opciones.action.label).toBe('Ver');
    opciones.action.onClick();
    expect(alHacer).toHaveBeenCalled();
    expect(anunciador.announce).not.toHaveBeenCalled();
  });

  it('errorHttp() traduce el HttpErrorResponse a español', () => {
    servicio.errorHttp('No se pudo cargar', new HttpErrorResponse({ status: 0 }), 'ms-reportes');

    expect(motor.error).toHaveBeenCalledWith('No se pudo cargar', jasmine.objectContaining({
      description: jasmine.stringMatching(/No hay conexión con ms-reportes/)
    }));
  });

  it('promesa() reemplaza el toast de carga por el de éxito (mismo id)', fakeAsync(() => {
    let resultado: number | undefined;
    servicio.promesa(Promise.resolve(3), { cargando: 'Guardando…', exito: (n) => `${n} cambios guardados` })
      .then((v) => (resultado = v));
    flushMicrotasks();

    expect(motor.loading).toHaveBeenCalledWith('Guardando…', jasmine.any(Object));
    expect(motor.success).toHaveBeenCalledWith('3 cambios guardados', jasmine.objectContaining({ id: 'carga-1' }));
    expect(resultado).toBe(3);
  }));

  it('promesa() muestra el error traducido y propaga el rechazo', fakeAsync(() => {
    let rechazo: unknown;
    servicio.promesa(Promise.reject(new HttpErrorResponse({ status: 403 })), { cargando: 'Eliminando…', exito: 'Eliminado' })
      .catch((e) => (rechazo = e));
    flushMicrotasks();

    expect(motor.error).toHaveBeenCalledWith(jasmine.stringMatching(/403/), jasmine.objectContaining({ id: 'carga-1' }));
    expect(rechazo).toEqual(jasmine.any(HttpErrorResponse));
  }));

  it('seguir() notifica éxito con el primer valor del observable', () => {
    const valores: string[] = [];
    of('a', 'b').pipe(servicio.seguir({ cargando: 'Cargando…', exito: 'Listo' })).subscribe((v) => valores.push(v));

    expect(valores).toEqual(['a', 'b']);
    expect(motor.success).toHaveBeenCalledTimes(1);
    expect(motor.success).toHaveBeenCalledWith('Listo', jasmine.objectContaining({ id: 'carga-1' }));
  });

  it('seguir() notifica el error y lo re-emite', () => {
    let error: unknown;
    throwError(() => new Error('boom'))
      .pipe(servicio.seguir({ cargando: 'Cargando…', exito: 'Listo', error: 'Falló la carga' }))
      .subscribe({ error: (e) => (error = e) });

    expect(motor.error).toHaveBeenCalledWith('Falló la carga', jasmine.objectContaining({ id: 'carga-1' }));
    expect(error).toEqual(jasmine.any(Error));
  });

  it('seguir() cierra el toast de carga si se cancela antes de resolver', () => {
    const sub = new Subject<number>().pipe(servicio.seguir({ cargando: 'Cargando…', exito: 'Listo' })).subscribe();
    sub.unsubscribe();

    expect(motor.dismiss).toHaveBeenCalledWith('carga-1');
    expect(motor.success).not.toHaveBeenCalled();
  });
});
