import { isPlatformBrowser } from '@angular/common';
import { Injectable, NgZone, PLATFORM_ID, inject } from '@angular/core';

/** Instancia de GSAP (tipo del export `gsap` del paquete, sin importarlo de forma estática). */
export type Gsap = typeof import('gsap').gsap;

/** Media query con la que se habilita el movimiento (lo contrario de reduced-motion). */
export const CON_MOVIMIENTO = '(prefers-reduced-motion: no-preference)';
export const SIN_MOVIMIENTO = '(prefers-reduced-motion: reduce)';

/**
 * Punto único de acceso a GSAP para las directivas de `shared/motion`.
 *
 * - Carga GSAP con `import()` dinámico: queda en un chunk aparte y no infla el
 *   bundle inicial. Solo se descarga cuando una directiva lo necesita.
 * - Registra ScrollTrigger una sola vez y solo si alguien lo pide.
 * - Solo en el navegador (en SSR/prerender devuelve null y no se anima nada).
 * - Todo corre fuera de la zona de Angular: los ticks de GSAP (60 por segundo)
 *   no disparan detección de cambios.
 */
@Injectable({ providedIn: 'root' })
export class MotionService {
  private readonly zone = inject(NgZone);
  private readonly navegador = isPlatformBrowser(inject(PLATFORM_ID));
  private gsap?: Promise<Gsap | null>;
  private gsapScroll?: Promise<Gsap | null>;

  /** true si el usuario pidió menos movimiento (o si no hay navegador). */
  reducedMotion(): boolean {
    if (!this.navegador || typeof matchMedia !== 'function') return true;
    return matchMedia(SIN_MOVIMIENTO).matches;
  }

  /** Devuelve GSAP (con ScrollTrigger registrado si `scroll`), o null si no se pudo cargar. */
  load(opciones: { scroll?: boolean } = {}): Promise<Gsap | null> {
    if (!this.navegador) return Promise.resolve(null);
    return this.zone.runOutsideAngular(() => {
      this.gsap ??= import('gsap').then(m => m.gsap).catch(() => null);
      if (!opciones.scroll) return this.gsap;
      this.gsapScroll ??= this.gsap.then(async g => {
        if (!g) return null;
        const { ScrollTrigger } = await import('gsap/ScrollTrigger');
        g.registerPlugin(ScrollTrigger);
        return g;
      }).catch(() => null);
      return this.gsapScroll;
    });
  }

  /** Ejecuta `fn` fuera de la zona de Angular. */
  outside<T>(fn: () => T): T {
    return this.zone.runOutsideAngular(fn);
  }
}
