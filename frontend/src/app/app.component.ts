import { Component, OnDestroy, OnInit } from '@angular/core';
import { Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { MsalBroadcastService, MsalService } from '@azure/msal-angular';
import {
  AuthenticationResult,
  EventMessage,
  EventType,
  InteractionStatus
} from '@azure/msal-browser';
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
    private router: Router,
    public auth: AuthService
  ) {}

  ngOnInit(): void {
    if (environment.demo) {
      return;
    }

    // Procesa la respuesta cuando Azure redirige nuevamente a la aplicación.
    this.msalService.handleRedirectObservable().subscribe({
      next: (result) => {
        if (result?.account) {
          this.msalService.instance.setActiveAccount(result.account);
          this.redirigirSegunRol();
        }
      },
      error: (err) =>
        console.error('Error procesando el redirect de MSAL', err)
    });

    // También detecta explícitamente un LOGIN_SUCCESS.
    this.msalBroadcastService.msalSubject$
      .pipe(
        filter(
          (msg: EventMessage) =>
            msg.eventType === EventType.LOGIN_SUCCESS
        ),
        takeUntil(this.destroying$)
      )
      .subscribe((result) => {
        const payload = result.payload as AuthenticationResult;

        this.msalService.instance.setActiveAccount(payload.account);
        this.redirigirSegunRol();
      });

    // Si la sesión ya existía y se recarga la página.
    this.msalBroadcastService.inProgress$
      .pipe(
        filter(
          (status: InteractionStatus) =>
            status === InteractionStatus.None
        ),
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

  private redirigirSegunRol(): void {
    if (this.auth.hasRole('Admin')) {
      this.router.navigate(['/admin']);
    } else {
      this.router.navigate(['/reportes']);
    }
  }

  get iniciales(): string {
    const nombre = this.auth.displayName.trim();

    if (!nombre) return '·';

    const partes = nombre.split(/\s+/);

    return (
      partes[0][0] +
      (partes[1]?.[0] ?? '')
    ).toUpperCase();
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
