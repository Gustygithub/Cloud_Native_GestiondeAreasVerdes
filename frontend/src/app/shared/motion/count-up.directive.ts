import { DOCUMENT } from '@angular/common';
import { Directive, ElementRef, OnDestroy, effect, inject, input, untracked } from '@angular/core';
import { MotionService } from './motion.service';

/**
 * Muestra un número entero y anima el cambio de valor (conteo) cuando llega un dato nuevo.
 *
 *   <strong [appCountUp]="totalReportes"></strong>
 *
 * Accesibilidad: el número que corre va en un <span aria-hidden> y el valor final en un
 * <span class="sr-only">, así una región aria-live anuncia solo el dato definitivo y no
 * cada número intermedio. Con reduced-motion (o sin GSAP) se pinta el valor final al tiro.
 * Solo cambia texto: no hay layout shift porque los dígitos usan tabular-nums (styles.scss).
 */
@Directive({ selector: '[appCountUp]', standalone: true })
export class CountUpDirective implements OnDestroy {
  private readonly motion = inject(MotionService);
  private readonly doc = inject(DOCUMENT);
  private readonly visible = this.doc.createElement('span');
  private readonly lector = this.doc.createElement('span');

  readonly appCountUp = input.required<number | null | undefined>();
  /** Duración del conteo en segundos. */
  readonly countUpDuration = input(0.6);

  private mostrado = 0;
  private tween?: { kill(): void };
  private destruida = false;

  constructor() {
    const host: HTMLElement = inject(ElementRef).nativeElement;
    this.visible.setAttribute('aria-hidden', 'true');
    this.visible.className = 'count-up-num';
    this.lector.className = 'sr-only';
    this.pintar(0);
    host.append(this.visible, this.lector);

    effect(() => {
      const valor = Number(this.appCountUp() ?? 0);
      untracked(() => this.animarHasta(Number.isFinite(valor) ? Math.round(valor) : 0));
    });
  }

  private animarHasta(destino: number): void {
    this.lector.textContent = String(destino);
    if (destino === this.mostrado || this.motion.reducedMotion()) {
      this.detener();
      this.pintar(destino);
      return;
    }
    this.motion.load().then(gsap => {
      if (this.destruida) return;
      this.detener();
      if (!gsap || this.motion.reducedMotion()) { this.pintar(destino); return; }
      const proxy = { v: this.mostrado };
      this.tween = gsap.to(proxy, {
        v: destino,
        duration: this.countUpDuration(),
        ease: 'power2.out',
        onUpdate: () => this.pintar(proxy.v),
        onComplete: () => this.pintar(destino)
      });
    });
  }

  private pintar(v: number): void {
    this.mostrado = Math.round(v);
    this.visible.textContent = String(this.mostrado);
  }

  private detener(): void {
    this.tween?.kill();
    this.tween = undefined;
  }

  ngOnDestroy(): void {
    this.destruida = true;
    this.detener();
  }
}
