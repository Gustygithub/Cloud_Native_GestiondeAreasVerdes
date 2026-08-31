import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from '../services/auth.service';

/**
 * Guard adicional (no reemplaza a MsalGuard, corre después): además de estar
 * autenticado, exige el rol Admin para entrar a /admin. Un Ciudadano autenticado
 * que intente entrar se manda de vuelta al home.
 */
export const adminGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  const router = inject(Router);

  if (auth.hasRole('Admin')) {
    return true;
  }
  return router.createUrlTree(['/']);
};
