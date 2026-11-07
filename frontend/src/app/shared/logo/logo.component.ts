import { ChangeDetectionStrategy, Component, input } from '@angular/core';

let secuencia = 0;

/**
 * Logo de Áreas Verdes Ciudadanas.
 * Isotipo: un pin de mapa (lugar de la comuna) que contiene una hoja (área verde),
 * con un brote lima como acento. Logotipo en Lexend.
 *
 * - variant "full": isotipo + nombre; "mark": solo isotipo.
 * - tone "light": texto blanco (sobre fondos oscuros); "dark": texto verde bosque.
 */
@Component({
  selector: 'app-logo',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <span class="logo" [class.light]="tone() === 'light'">
      <svg class="mark" viewBox="0 0 48 48" [attr.width]="size()" [attr.height]="size()"
           role="img" [attr.aria-label]="variant() === 'mark' ? 'Áreas Verdes Ciudadanas' : null"
           [attr.aria-hidden]="variant() === 'mark' ? null : 'true'" focusable="false">
        <defs>
          <linearGradient [attr.id]="gid" x1="8" y1="3" x2="40" y2="44" gradientUnits="userSpaceOnUse">
            <stop offset="0" stop-color="#22c55e" />
            <stop offset=".55" stop-color="#15803d" />
            <stop offset="1" stop-color="#0b3d22" />
          </linearGradient>
        </defs>
        <path [attr.fill]="'url(#' + gid + ')'"
              d="M24 3C14.6 3 7 10.4 7 19.6c0 11.7 14.3 23.6 15.9 24.9a1.8 1.8 0 0 0 2.2 0C26.7 43.2 41 31.3 41 19.6 41 10.4 33.4 3 24 3Z" />
        <path fill="#ffffff"
              d="M15.6 27.2C14.6 18.4 20.4 12.4 31.6 11.8c.9 10.7-5 16.7-14 16.1Z" />
        <path fill="none" stroke="#15803d" stroke-width="2" stroke-linecap="round"
              d="M15.2 30.5c2.9-5.3 6.8-9.2 12-12.2" />
        <circle cx="33.5" cy="29" r="3.2" fill="#a3e635" />
      </svg>
      @if (variant() === 'full') {
        <span class="wordmark">
          <span class="name">Áreas Verdes</span>
          <span class="sub">Ciudadanas</span>
        </span>
      }
    </span>
  `,
  styles: [`
    :host { display: inline-flex; }
    .logo { display: inline-flex; align-items: center; gap: .6rem; color: var(--green-900); }
    .logo.light { color: #fff; }
    .mark { flex-shrink: 0; filter: drop-shadow(0 4px 10px rgba(11, 61, 34, .25)); }
    .wordmark { display: flex; flex-direction: column; line-height: 1.05; }
    .name { font-family: var(--font-head); font-weight: 700; font-size: 1.08rem; letter-spacing: -.01em; }
    .sub {
      font-family: var(--font-body); font-size: .72rem; font-weight: 700;
      text-transform: uppercase; letter-spacing: .14em; opacity: .8;
    }
  `]
})
export class LogoComponent {
  readonly variant = input<'full' | 'mark'>('full');
  readonly tone = input<'dark' | 'light'>('dark');
  readonly size = input<number>(40);
  protected readonly gid = `av-logo-grad-${++secuencia}`;
}
