import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from '../services/auth.service';
import { NotificacionesService } from '../../shared/feedback/notificaciones.service';

/**
 * Solo para administradores. Un usuario con sesión pero sin rol Admin (enlace guardado,
 * URL escrita a mano) se lleva a /reportes con un aviso que explica por qué.
 * Sin sesión no se avisa nada aquí: sessionGuard corre antes y se encarga del mensaje.
 */
export const adminGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  const router = inject(Router);

  if (auth.hasRole('Admin')) {
    return true;
  }

  if (auth.isLoggedIn()) {
    inject(NotificacionesService).advertencia(
      'No tienes acceso a esta sección',
      'El panel de administración es solo para administradores. Te llevamos a tus reportes.',
      { id: 'acceso-restringido' }
    );
  }

  return router.createUrlTree(['/reportes']);
};
