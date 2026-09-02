import { Component, OnDestroy, OnInit } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { MsalBroadcastService, MsalService } from '@azure/msal-angular';
import { AuthenticationResult, EventMessage, EventType, InteractionStatus } from '@azure/msal-browser';
import { Subject } from 'rxjs';
import { filter, takeUntil } from 'rxjs/operators';
import { AuthService } from './core/services/auth.service';
import { environment } from '../environments/environment';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  templateUrl: './app.component.html',
  styleUrl: './app.component.scss'
})
export class AppComponent implements OnInit, OnDestroy {
  private readonly destroying$ = new Subject<void>();
  menuAbierto = false;

  constructor(
    private msalBroadcastService: MsalBroadcastService,
    private msalService: MsalService,
    public auth: AuthService
  ) {}

  ngOnInit(): void {
    // En modo demo no se usa MSAL/Azure: el login es local (ver AuthService).
    if (environment.demo) {
      return;
    }

    // Procesa la respuesta del redirect al volver de Azure AD (imprescindible en
    // flujo Redirect: lee el hash, cierra la interacción y evita que MSAL quede
    // "trabado" con interaction_in_progress).
    this.msalService.handleRedirectObservable().subscribe({
      next: (result) => {
        if (result?.account) {
          this.msalService.instance.setActiveAccount(result.account);
        }
      },
      error: (err) => console.error('Error procesando el redirect de MSAL', err)
    });

    // Activa la cuenta apenas termina un login exitoso (redirect flow).
    this.msalBroadcastService.msalSubject$
      .pipe(
        filter((msg: EventMessage) => msg.eventType === EventType.LOGIN_SUCCESS),
        takeUntil(this.destroying$)
      )
      .subscribe((result) => {
        const payload = result.payload as AuthenticationResult;
        this.msalService.instance.setActiveAccount(payload.account);
      });

    // Cubre el caso de refrescar la página ya logueado: MSAL restaura la cuenta desde
    // localStorage pero no la marca como "activa" automáticamente.
    this.msalBroadcastService.inProgress$
      .pipe(
        filter((status: InteractionStatus) => status === InteractionStatus.None),
        takeUntil(this.destroying$)
      )
      .subscribe(() => this.activarCuentaSiFalta());
  }

  private activarCuentaSiFalta(): void {
    const activa = this.msalService.instance.getActiveAccount();
    const cuentas = this.msalService.instance.getAllAccounts();
    if (!activa && cuentas.length > 0) {
      this.msalService.instance.setActiveAccount(cuentas[0]);
    }
  }

  get iniciales(): string {
    const nombre = this.auth.displayName.trim();
    if (!nombre) return '·';
    const partes = nombre.split(/\s+/);
    return (partes[0][0] + (partes[1]?.[0] ?? '')).toUpperCase();
  }

  cerrarMenu(): void {
    this.menuAbierto = false;
  }

  logout(): void {
    this.auth.logout();
  }

  ngOnDestroy(): void {
    this.destroying$.next();
    this.destroying$.complete();
  }
}
