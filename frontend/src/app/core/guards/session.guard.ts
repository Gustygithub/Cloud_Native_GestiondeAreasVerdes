import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from '../services/auth.service';
import { NotificacionesService } from '../../shared/feedback/notificaciones.service';

/**
 * Exige sesión iniciada para entrar a una ruta. Funciona tanto en modo demo
 * (login local) como en modo real (MSAL/Azure). Si no hay sesión, manda al home
 * con `?volver=<ruta pedida>` y explica por qué; tras iniciar sesión se vuelve a esa ruta.
 *
 * Nota: para el login real de Azure, se puede usar además MsalGuard (ver app.config.ts),
 * que dispara el redirect automáticamente. Este guard cubre ambos escenarios.
 */
export const sessionGuard: CanActivateFn = (_route, state) => {
  const auth = inject(AuthService);
  const router = inject(Router);

  if (auth.isLoggedIn()) {
    return true;
  }

  inject(NotificacionesService).info(
    'Inicia sesión para continuar',
    'Necesitas una cuenta para ver esta sección.',
    { id: 'requiere-sesion' }
  );
  return router.createUrlTree(['/'], { queryParams: { volver: state.url } });
};
