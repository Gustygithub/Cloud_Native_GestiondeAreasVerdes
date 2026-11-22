import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { AuthService } from '../services/auth.service';
import { NotificacionesService } from '../../shared/feedback';
import { crearNotificacionesFalso } from '../../shared/feedback/feedback.testing';
import { adminGuard } from './admin.guard';
import { sessionGuard } from './session.guard';

describe('Guards de sesión y rol', () => {
  let notificaciones: jasmine.SpyObj<NotificacionesService>;
  let auth: { isLoggedIn: jasmine.Spy; hasRole: jasmine.Spy };
  const ruta = {} as ActivatedRouteSnapshot;
  const estado = (url: string) => ({ url }) as RouterStateSnapshot;

  beforeEach(() => {
    notificaciones = crearNotificacionesFalso();
    auth = { isLoggedIn: jasmine.createSpy('isLoggedIn'), hasRole: jasmine.createSpy('hasRole') };
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AuthService, useValue: auth },
        { provide: NotificacionesService, useValue: notificaciones }
      ]
    });
  });

  const correr = (guard: typeof adminGuard, url: string) =>
    TestBed.runInInjectionContext(() => guard(ruta, estado(url)));
  const url = (r: unknown) => TestBed.inject(Router).serializeUrl(r as UrlTree);

  describe('sessionGuard', () => {
    it('deja pasar con sesión y no avisa', () => {
      auth.isLoggedIn.and.returnValue(true);
      expect(correr(sessionGuard, '/reportes')).toBeTrue();
      expect(notificaciones.info).not.toHaveBeenCalled();
    });

    it('sin sesión lleva al inicio conservando el destino y explica por qué', () => {
      auth.isLoggedIn.and.returnValue(false);
      expect(url(correr(sessionGuard, '/admin/kafka'))).toBe('/?volver=%2Fadmin%2Fkafka');
      expect(notificaciones.info).toHaveBeenCalledWith(
        'Inicia sesión para continuar', 'Necesitas una cuenta para ver esta sección.', jasmine.any(Object));
    });
  });

  describe('adminGuard', () => {
    it('deja pasar a un Admin', () => {
      auth.hasRole.and.returnValue(true);
      expect(correr(adminGuard, '/admin')).toBeTrue();
      expect(notificaciones.advertencia).not.toHaveBeenCalled();
    });

    it('a un usuario sin rol Admin lo lleva a /reportes con una advertencia', () => {
      auth.hasRole.and.returnValue(false);
      auth.isLoggedIn.and.returnValue(true);
      expect(url(correr(adminGuard, '/admin/metricas'))).toBe('/reportes');
      expect(notificaciones.advertencia).toHaveBeenCalledWith(
        'No tienes acceso a esta sección', jasmine.stringContaining('solo para administradores'), jasmine.any(Object));
    });

    it('sin sesión no duplica el aviso (lo da sessionGuard)', () => {
      auth.hasRole.and.returnValue(false);
      auth.isLoggedIn.and.returnValue(false);
      correr(adminGuard, '/admin');
      expect(notificaciones.advertencia).not.toHaveBeenCalled();
    });
  });
});
