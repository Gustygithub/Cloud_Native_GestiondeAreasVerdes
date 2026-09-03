import { Injectable } from '@angular/core';
import { MsalService } from '@azure/msal-angular';
import { AccountInfo } from '@azure/msal-browser';
import { environment } from '../../../environments/environment';

interface DemoUser { name: string; email: string; roles: string[]; }
const DEMO_KEY = 'demo-user';

@Injectable({ providedIn: 'root' })
export class AuthService {
  private readonly demo = environment.demo === true;

  constructor(private msalService: MsalService) {}

  /* ============ LOGIN REAL (Azure AD / MSAL) ============ */
  login(): void {
    this.msalService.loginRedirect({
      scopes: [environment.azureAd.apiScope]
    });
  }

  logout(): void {
    if (this.demo) {
      localStorage.removeItem(DEMO_KEY);
      // Recarga para reiniciar el estado de la app en modo demo.
      window.location.assign('/');
      return;
    }
    this.msalService.logoutRedirect();
  }

  /* ============ LOGIN DEMO (local, sin Azure) ============ */
  loginDemo(rol: 'Admin' | 'Ciudadano'): void {
    const user: DemoUser = rol === 'Admin'
      ? { name: 'Admin Demo', email: 'admin@demo.cl', roles: ['Admin'] }
      : { name: 'Ana Ciudadana', email: 'ciudadano@demo.cl', roles: ['Ciudadano'] };
    localStorage.setItem(DEMO_KEY, JSON.stringify(user));
    window.location.assign('/');
  }

  private get demoUser(): DemoUser | null {
    if (!this.demo) return null;
    const raw = localStorage.getItem(DEMO_KEY);
    return raw ? JSON.parse(raw) as DemoUser : null;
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

  hasRole(rol: string): boolean {
    return this.roles.includes(rol);
  }
}
