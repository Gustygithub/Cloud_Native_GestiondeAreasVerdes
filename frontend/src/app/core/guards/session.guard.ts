import { inject } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { AuthService } from '../services/auth.service';

/**
 * Exige sesión iniciada para entrar a una ruta. Funciona tanto en modo demo
 * (login local) como en modo real (MSAL/Azure). Si no hay sesión, manda al home,
 * donde está el botón de inicio de sesión.
 *
 * Nota: para el login real de Azure, se puede usar además MsalGuard (ver app.config.ts),
 * que dispara el redirect automáticamente. Este guard cubre ambos escenarios.
 */
export const sessionGuard: CanActivateFn = () => {
  const auth = inject(AuthService);
  const router = inject(Router);
  return auth.isLoggedIn() ? true : router.createUrlTree(['/']);
};
