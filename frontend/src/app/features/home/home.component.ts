import { Component, HostListener, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { AuthService, esInteraccionEnCurso } from '../../core/services/auth.service';
import { environment } from '../../../environments/environment';
import { IconComponent } from '../../shared/icon/icon.component';
import { LogoComponent } from '../../shared/logo/logo.component';
import { RevealDirective } from '../../shared/motion';
import { NotificacionesService } from '../../shared/feedback/notificaciones.service';

type RolDemo = 'Admin' | 'Ciudadano';

@Component({
  selector: 'app-home',
  standalone: true,
  imports: [RouterLink, IconComponent, LogoComponent, RevealDirective],
  templateUrl: './home.component.html',
  styleUrl: './home.component.scss'
})
export class HomeComponent {
  readonly demo = environment.demo === true;
  private readonly notificaciones = inject(NotificacionesService);
  private readonly router = inject(Router);

  /** Entre el clic y el redirect (Microsoft o recarga demo): bloquea los botones de ingreso. */
  readonly iniciando = signal(false);
  /** Rol demo pulsado, para cambiar solo su texto a "Entrando…". */
  readonly rolEntrando = signal<RolDemo | null>(null);

  constructor(public auth: AuthService) {}

  login(): void {
    if (this.iniciando()) return;
    this.iniciando.set(true);
    this.auth.login(this.volver()).subscribe({
      error: (err: unknown) => {
        this.iniciando.set(false);
        if (esInteraccionEnCurso(err)) {
          this.notificaciones.info('Ya estamos abriendo el inicio de sesión', 'Espera un momento…');
          return;
        }
        console.error('No se pudo abrir el login de MSAL', err);
        this.notificaciones.error('No pudimos abrir el inicio de sesión', 'Recarga la página e inténtalo de nuevo.');
      }
    });
  }

  loginDemo(rol: RolDemo): void {
    if (this.iniciando()) return;
    this.iniciando.set(true);
    this.rolEntrando.set(rol);
    if (!this.auth.loginDemo(rol, this.volver())) {
      this.iniciando.set(false);
      this.rolEntrando.set(null);
      this.notificaciones.error(
        'No pudimos iniciar la sesión demo',
        'Tu navegador está bloqueando el almacenamiento local. Desactiva la navegación privada o permite el almacenamiento del sitio.'
      );
    }
  }

  /**
   * Si el usuario vuelve con "Atrás" desde Microsoft y el navegador restaura esta página desde
   * la bfcache, el estado "Redirigiendo…" quedaría congelado: se reactivan los botones.
   */
  @HostListener('window:pageshow', ['$event'])
  alRestaurarPagina(evento: PageTransitionEvent): void {
    if (!evento.persisted) return;
    this.iniciando.set(false);
    this.rolEntrando.set(null);
  }

  /** Ruta protegida que el usuario pidió antes de iniciar sesión (la deja sessionGuard). */
  private volver(): string | null {
    return this.router.parseUrl(this.router.url).queryParamMap.get('volver');
  }
}
