import { Injectable } from '@angular/core';
import { MsalService } from '@azure/msal-angular';
import { AccountInfo } from '@azure/msal-browser';

@Injectable({ providedIn: 'root' })
export class AuthService {
  constructor(private msalService: MsalService) {}

  login(): void {
    this.msalService.loginRedirect();
  }

  logout(): void {
    this.msalService.logoutRedirect();
  }

  isLoggedIn(): boolean {
    return this.msalService.instance.getAllAccounts().length > 0;
  }

  get account(): AccountInfo | null {
    return this.msalService.instance.getActiveAccount() ?? this.msalService.instance.getAllAccounts()[0] ?? null;
  }

  get displayName(): string {
    return this.account?.name ?? this.account?.username ?? '';
  }

  /** Lee el claim "roles" (App Roles de Azure AD) del ID token. Se usa para controlar la UI. */
  get roles(): string[] {
    const claims = this.account?.idTokenClaims as { roles?: string[] } | undefined;
    return claims?.roles ?? [];
  }

  hasRole(rol: string): boolean {
    return this.roles.includes(rol);
  }
}
