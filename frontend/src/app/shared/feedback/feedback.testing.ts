import { Observable, of } from 'rxjs';
import { ConfirmacionService } from './confirmacion.service';
import { NotificacionesService } from './notificaciones.service';

/**
 * Sustituto de NotificacionesService para specs de componentes:
 *   { provide: NotificacionesService, useValue: crearNotificacionesFalso() }
 * promesa() y seguir() dejan pasar el valor/error sin mostrar nada.
 */
export function crearNotificacionesFalso() {
  return {
    exito: jasmine.createSpy('exito').and.returnValue(1),
    error: jasmine.createSpy('error').and.returnValue(1),
    info: jasmine.createSpy('info').and.returnValue(1),
    advertencia: jasmine.createSpy('advertencia').and.returnValue(1),
    errorHttp: jasmine.createSpy('errorHttp').and.returnValue(1),
    cargando: jasmine.createSpy('cargando').and.returnValue(1),
    cerrar: jasmine.createSpy('cerrar'),
    promesa: jasmine.createSpy('promesa').and.callFake(<T>(p: Promise<T> | (() => Promise<T>)) =>
      typeof p === 'function' ? p() : p),
    seguir: jasmine.createSpy('seguir').and.returnValue(<T>(fuente: Observable<T>) => fuente)
  } as unknown as jasmine.SpyObj<NotificacionesService>;
}

/**
 * Sustituto de ConfirmacionService: responde siempre `respuesta` sin abrir el diálogo.
 *   { provide: ConfirmacionService, useValue: crearConfirmacionFalsa(true) }
 */
export function crearConfirmacionFalsa(respuesta = true) {
  return {
    confirmar: jasmine.createSpy('confirmar').and.callFake(() => of(respuesta))
  } as unknown as jasmine.SpyObj<ConfirmacionService>;
}
