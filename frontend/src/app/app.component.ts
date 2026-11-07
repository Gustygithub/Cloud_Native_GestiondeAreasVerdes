import { Component, ElementRef, HostListener, OnDestroy, OnInit } from '@angular/core';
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
import { IconComponent } from './shared/icon/icon.component';
import { LogoComponent } from './shared/logo/logo.component';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [RouterOutlet, RouterLink, RouterLinkActive, IconComponent, LogoComponent],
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
    private host: ElementRef<HTMLElement>,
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

  alternarMenu(): void {
    if (this.menuAbierto) {
      this.cerrarMenu();
      return;
    }
    this.menuAbierto = true;
    // Tras renderizar el drawer, lleva el foco dentro de #menu-lateral.
    setTimeout(() => this.enfocarDentroDelMenu());
  }

  /** Cierra el menú; si estaba abierto devuelve el foco al botón que lo abrió. */
  cerrarMenu(): void {
    if (!this.menuAbierto) return;
    this.menuAbierto = false;
    // .main deja de ser inert tras la detección de cambios: enfoca después.
    setTimeout(() => this.buscar('.hamburguesa')?.focus());
  }

  /** Cierra el menú lateral móvil con la tecla Escape. */
  @HostListener('document:keydown.escape')
  alPresionarEscape(): void {
    if (this.menuAbierto) {
      this.cerrarMenu();
    }
  }

  private enfocarDentroDelMenu(): void {
    if (!this.menuAbierto) return;
    const cerrar = this.buscar('#menu-lateral .cerrar');
    cerrar?.focus();
    // Si el botón cerrar no es enfocable (oculto en escritorio), usa el primer enlace.
    if (document.activeElement !== cerrar) {
      this.buscar('#menu-lateral .nav a')?.focus();
    }
  }

  private buscar(selector: string): HTMLElement | null {
    return this.host.nativeElement.querySelector<HTMLElement>(selector);
  }

  /** Mueve el foco al contenido principal (enlace "Saltar al contenido"). */
  irAlContenido(evento: Event): void {
    evento.preventDefault();
    document.getElementById('contenido')?.focus();
  }

  logout(): void {
    this.auth.logout();
  }

  ngOnDestroy(): void {
    this.destroying$.next();
    this.destroying$.complete();
  }
}
