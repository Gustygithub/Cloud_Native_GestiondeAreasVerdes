import { Component, ElementRef, HostListener, OnDestroy, OnInit, inject, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { BreakpointObserver } from '@angular/cdk/layout';
import { NavigationError, Router, RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { MsalBroadcastService, MsalService } from '@azure/msal-angular';
import {
  AuthenticationResult,
  EventMessage,
  EventType,
  InteractionStatus
} from '@azure/msal-browser';
import { Subject } from 'rxjs';
import { filter, map, takeUntil } from 'rxjs/operators';
import { NgxSonnerToaster } from 'ngx-sonner';
import { AuthService, esInteraccionEnCurso, rutaInternaSegura } from './core/services/auth.service';
import { environment } from '../environments/environment';
import { IconComponent } from './shared/icon/icon.component';
import { LogoComponent } from './shared/logo/logo.component';
// Import directo (no el barril ./shared/feedback): el barril arrastra ConfirmacionService y con
// él el Dialog/Overlay de la CDK al bundle inicial; solo lo usan las rutas diferidas.
import { NotificacionesService } from './shared/feedback/notificaciones.service';
import { ToasterAccesibleDirective } from './shared/feedback/toaster-accesible.directive';

@Component({
  selector: 'app-root',
  standalone: true,
  imports: [RouterOutlet, RouterLink, RouterLinkActive, IconComponent, LogoComponent, NgxSonnerToaster, ToasterAccesibleDirective],
  templateUrl: './app.component.html',
  styleUrl: './app.component.scss'
})
export class AppComponent implements OnInit, OnDestroy {
  private readonly destroying$ = new Subject<void>();
  private readonly notificaciones = inject(NotificacionesService);
  menuAbierto = false;

  /** Entre el clic en "Cerrar sesión" y el redirect: evita el doble clic (interaction_in_progress). */
  readonly saliendo = signal(false);

  /** Toasts abajo a la derecha en escritorio; arriba al centro en móvil (no tapan la barra inferior ni el pulgar). */
  readonly posicionToaster = toSignal(
    inject(BreakpointObserver)
      .observe('(max-width: 600px)')
      .pipe(map((estado) => (estado.matches ? 'top-center' : 'bottom-right') as 'top-center' | 'bottom-right')),
    { initialValue: 'bottom-right' as 'top-center' | 'bottom-right' }
  );

  constructor(
    private msalBroadcastService: MsalBroadcastService,
    private msalService: MsalService,
    private router: Router,
    private host: ElementRef<HTMLElement>,
    public auth: AuthService
  ) {}

  ngOnInit(): void {
    this.mostrarAvisoPendiente();
    this.escucharErroresDeNavegacion();

    if (environment.demo) {
      return;
    }

    // Procesa la respuesta cuando Azure redirige nuevamente a la aplicación.
    this.msalService.handleRedirectObservable().subscribe({
      next: (result) => {
        if (result?.account) {
          this.msalService.instance.setActiveAccount(result.account);
          this.alIniciarSesion(result.state);
        }
      },
      error: (err) => {
        // Traza técnica solamente: el detalle de MSAL nunca se muestra al usuario.
        console.error('Error procesando el redirect de MSAL', err);
        this.notificaciones.error(
          'No pudimos iniciar tu sesión',
          'Microsoft no completó el ingreso. Vuelve a intentarlo; si persiste, revisa que tu cuenta esté habilitada.',
          { id: 'login-fallido', accion: { etiqueta: 'Reintentar', alHacer: () => this.iniciarSesion() } }
        );
      }
    });

    // Eventos de MSAL: login correcto o fallido, y token vencido al llamar a la API.
    this.msalBroadcastService.msalSubject$
      .pipe(
        filter(
          (msg: EventMessage) =>
            msg.eventType === EventType.LOGIN_SUCCESS ||
            msg.eventType === EventType.LOGIN_FAILURE ||
            msg.eventType === EventType.ACQUIRE_TOKEN_FAILURE
        ),
        takeUntil(this.destroying$)
      )
      .subscribe((msg) => {
        if (msg.eventType === EventType.LOGIN_SUCCESS) {
          const payload = msg.payload as AuthenticationResult;
          this.msalService.instance.setActiveAccount(payload.account);
          this.alIniciarSesion(payload.state);
        } else if (msg.eventType === EventType.LOGIN_FAILURE) {
          this.notificaciones.error('No pudimos iniciar tu sesión', 'Inténtalo de nuevo.', {
            id: 'login-fallido',
            accion: { etiqueta: 'Reintentar', alHacer: () => this.iniciarSesion() }
          });
        } else {
          this.notificaciones.advertencia('Tu sesión expiró', 'Vuelve a iniciar sesión para seguir trabajando.', {
            id: 'sesion-expirada',
            accion: { etiqueta: 'Iniciar sesión', alHacer: () => this.iniciarSesion() }
          });
        }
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

  /**
   * Tras un login real: confirma la sesión, orienta si la cuenta no tiene App Roles y lleva
   * al destino pedido antes del login (`state`) o al panel según el rol.
   * El handleRedirect y el LOGIN_SUCCESS pueden llegar los dos: los ids fijos evitan toasts dobles.
   */
  private alIniciarSesion(volver?: string): void {
    const nombre = this.auth.displayName;
    this.notificaciones.exito('Sesión iniciada', nombre ? `Hola, ${nombre}` : undefined, { id: 'sesion-iniciada' });
    if (this.auth.roles.length === 0) {
      this.notificaciones.info(
        'Entraste como ciudadano',
        'Si eres funcionario municipal y necesitas el panel de administración, pide a TI que te asigne el rol Admin.',
        { id: 'sin-roles', duracion: 8000 }
      );
    }
    this.redirigirSegunRol(volver);
  }

  private redirigirSegunRol(volver?: string): void {
    const destino = rutaInternaSegura(volver) ?? (this.auth.hasRole('Admin') ? '/admin' : '/reportes');
    this.router.navigateByUrl(destino).then(
      (ok) => {
        if (!ok && this.router.url !== destino) {
          this.notificaciones.advertencia('No pudimos abrir tu panel', 'Usa el menú lateral para continuar.', {
            id: 'panel-no-abierto'
          });
        }
      },
      () => this.avisarFalloDeCarga()
    );
  }

  /** Fallos de navegación (p. ej. el chunk perezoso de Métricas o Kafka no carga). */
  private escucharErroresDeNavegacion(): void {
    this.router.events
      .pipe(filter((e): e is NavigationError => e instanceof NavigationError), takeUntil(this.destroying$))
      .subscribe((e) => {
        console.error('Error de navegación', e.error);
        this.avisarFalloDeCarga();
      });
  }

  private avisarFalloDeCarga(): void {
    this.notificaciones.error('No pudimos cargar la sección', 'Revisa tu conexión y recarga la página.', {
      id: 'error-navegacion',
      accion: { etiqueta: 'Recargar', alHacer: () => location.reload() }
    });
  }

  /** Avisos de un solo uso que quedaron antes de una recarga o del redirect de Microsoft. */
  private mostrarAvisoPendiente(): void {
    if (this.auth.consumirDemoReiniciada()) {
      this.notificaciones.advertencia('Tu sesión demo se reinició', 'Vuelve a elegir un rol para entrar.');
    }
    const aviso = this.auth.consumirAviso();
    if (aviso === 'logout') {
      // Si la sesión sigue activa el logout no llegó a completarse: no se confirma.
      if (!this.auth.isLoggedIn()) this.notificaciones.info('Cerraste sesión', 'Hasta pronto.');
    } else if (aviso && this.auth.isLoggedIn()) {
      this.notificaciones.exito(aviso === 'demo-Admin' ? 'Entraste como Administrador (demo)' : 'Entraste como Ciudadano (demo)');
    }
  }

  /** Reintento desde un toast: abre el login de Microsoft y explica si no se pudo. */
  iniciarSesion(): void {
    this.auth.login().subscribe({
      error: (err: unknown) => {
        if (esInteraccionEnCurso(err)) {
          this.notificaciones.info('Ya estamos abriendo el inicio de sesión', 'Espera un momento…');
          return;
        }
        console.error('No se pudo abrir el login de MSAL', err);
        this.notificaciones.error('No pudimos abrir el inicio de sesión', 'Recarga la página e inténtalo de nuevo.');
      }
    });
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

  /** Vuelta con "Atrás" desde el logout de Microsoft (página restaurada de la bfcache): reactiva "Cerrar sesión". */
  @HostListener('window:pageshow', ['$event'])
  alRestaurarPagina(evento: PageTransitionEvent): void {
    if (evento.persisted) this.saliendo.set(false);
  }

  logout(): void {
    if (this.saliendo()) return;
    this.saliendo.set(true);
    this.auth.logout().subscribe({
      error: (err: unknown) => {
        this.saliendo.set(false);
        if (esInteraccionEnCurso(err)) {
          this.notificaciones.info('Ya estamos cerrando tu sesión', 'Espera un momento…');
          return;
        }
        console.error('No se pudo cerrar la sesión de MSAL', err);
        this.notificaciones.error('No pudimos cerrar tu sesión', 'Recarga la página e inténtalo de nuevo.');
      }
    });
  }

  ngOnDestroy(): void {
    this.destroying$.next();
    this.destroying$.complete();
  }
}
