import { Injectable } from '@angular/core';
import { MsalService } from '@azure/msal-angular';
import { AccountInfo } from '@azure/msal-browser';
import { EMPTY, Observable, throwError } from 'rxjs';
import { catchError } from 'rxjs/operators';
import { environment } from '../../../environments/environment';

interface DemoUser { name: string; email: string; roles: string[]; }
const DEMO_KEY = 'demo-user';
const AVISO_KEY = 'aviso-sesion';

/**
 * Avisos de un solo uso que sobreviven a una recarga o a la ida y vuelta a Microsoft
 * (sessionStorage de la misma pestaña). AppComponent los consume y los muestra al arrancar.
 */
export type AvisoSesion = 'demo-Admin' | 'demo-Ciudadano' | 'logout';
const AVISOS: readonly AvisoSesion[] = ['demo-Admin', 'demo-Ciudadano', 'logout'];

/** true si MSAL rechazó la acción porque ya hay un login/logout en curso (p. ej. doble clic). */
export function esInteraccionEnCurso(err: unknown): boolean {
  return (err as { errorCode?: string } | null)?.errorCode === 'interaction_in_progress';
}

/**
 * Valida una ruta de retorno ("volver") para no abrir redirecciones a otros sitios:
 * solo rutas internas que empiezan con "/" (no "//" ni "/\").
 */
export function rutaInternaSegura(ruta: string | null | undefined): string | null {
  if (!ruta || !ruta.startsWith('/') || ruta.startsWith('//') || ruta.startsWith('/\\')) return null;
  return ruta === '/' ? null : ruta;
}

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly demo = environment.demo === true;
  private demoReiniciada = false;

  constructor(private msalService: MsalService) {}

  /* ============ LOGIN REAL (Azure AD / MSAL) ============ */
  /**
   * Abre el login de Microsoft. Devuelve el Observable de MSAL para que la UI muestre el
   * error (p. ej. interaction_in_progress) en vez de perderlo. `volver` viaja en `state`
   * y AppComponent navega a esa ruta al regresar.
   */
  login(volver?: string | null): Observable<void> {
    const destino = rutaInternaSegura(volver);
    return this.msalService.loginRedirect({
      scopes: [environment.azureAd.apiScope],
      ...(destino ? { state: destino } : {})
    });
  }

  /**
   * Cierra la sesión y deja el aviso "Cerraste sesión" para cuando la app vuelva a cargar.
   * En modo real devuelve el Observable de MSAL (si falla, se borra el aviso y se propaga).
   */
  logout(): Observable<void> {
    this.dejarAviso('logout');
    if (this.demo) {
      try {
        localStorage.removeItem(DEMO_KEY);
      } catch {
        /* almacenamiento bloqueado: la recarga igual reinicia la app */
      }
      // Recarga para reiniciar el estado de la app en modo demo.
      window.location.assign('/');
      return EMPTY;
    }
    return this.msalService.logoutRedirect().pipe(
      catchError((err: unknown) => {
        this.consumirAviso();
        return throwError(() => err);
      })
    );
  }

  /* ============ LOGIN DEMO (local, sin Azure) ============ */
  /**
   * Guarda el usuario demo y recarga. Devuelve false (sin recargar) si el navegador
   * bloquea localStorage, para que la UI lo explique.
   */
  loginDemo(rol: 'Admin' | 'Ciudadano', volver?: string | null): boolean {
    const user: DemoUser = rol === 'Admin'
      ? { name: 'Admin Demo', email: 'admin@demo.cl', roles: ['Admin'] }
      : { name: 'Ana Ciudadana', email: 'ciudadano@demo.cl', roles: ['Ciudadano'] };
    try {
      localStorage.setItem(DEMO_KEY, JSON.stringify(user));
    } catch {
      return false;
    }
    this.dejarAviso(rol === 'Admin' ? 'demo-Admin' : 'demo-Ciudadano');
    window.location.assign(rutaInternaSegura(volver) ?? '/');
    return true;
  }

  private get demoUser(): DemoUser | null {
    if (!this.demo) return null;
    let raw: string | null;
    try {
      raw = localStorage.getItem(DEMO_KEY);
    } catch {
      return null;
    }
    if (!raw) return null;
    try {
      return JSON.parse(raw) as DemoUser;
    } catch {
      // Valor corrupto o de una versión anterior: se descarta en vez de romper la app.
      try { localStorage.removeItem(DEMO_KEY); } catch { /* sin almacenamiento */ }
      this.demoReiniciada = true;
      return null;
    }
  }

  /** true una sola vez si se descartó una sesión demo corrupta. */
  consumirDemoReiniciada(): boolean {
    this.isLoggedIn();
    const valor = this.demoReiniciada;
    this.demoReiniciada = false;
    return valor;
  }

  /* ============ Avisos de un solo uso ============ */
  dejarAviso(aviso: AvisoSesion): void {
    try { sessionStorage.setItem(AVISO_KEY, aviso); } catch { /* sin almacenamiento: no hay aviso */ }
  }

  consumirAviso(): AvisoSesion | null {
    try {
      const valor = sessionStorage.getItem(AVISO_KEY);
      sessionStorage.removeItem(AVISO_KEY);
      return AVISOS.includes(valor as AvisoSesion) ? (valor as AvisoSesion) : null;
    } catch {
      return null;
    }
  }

  /* ============ Estado de sesión (común) ============ */
  isLoggedIn(): boolean {
    if (this.demo) return this.demoUser !== null;
    return this.msalService.instance.getAllAccounts().length > 0;
  }

  get account(): AccountInfo | null {
    return this.msalService.instance.getActiveAccount()
      ?? this.msalService.instance.getAllAccounts()[0] ?? null;
  }

  get displayName(): string {
    if (this.demo) return this.demoUser?.name ?? '';
    return this.account?.name ?? this.account?.username ?? '';
  }

  /** Email del usuario autenticado (para resolver "mis reportes" en modo demo). */
  get email(): string {
    if (this.demo) return this.demoUser?.email ?? '';
    return this.account?.username ?? '';
  }

  /** Lee el claim "roles" (App Roles de Azure AD) del ID token; en demo, del usuario local. */
  get roles(): string[] {
    if (this.demo) return this.demoUser?.roles ?? [];
    const claims = this.account?.idTokenClaims as { roles?: string[] } | undefined;
    return claims?.roles ?? [];
  }

  /** Etiqueta legible del rol para la UI: sin App Roles asignados se trata como ciudadano. */
  get etiquetaRol(): string {
    if (this.hasRole('Admin')) return 'Administrador';
    return this.roles.length ? this.roles.join(', ') : 'Ciudadano';
  }

  hasRole(rol: string): boolean {
    return this.roles.includes(rol);
  }
}
