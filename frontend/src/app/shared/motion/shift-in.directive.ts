import { Directive, ElementRef, OnDestroy, effect, inject, input, untracked } from '@angular/core';
import { MotionService } from './motion.service';

/**
 * Desplazamiento suave de un gráfico de streaming (p. ej. el <g> con la línea de eventos/min).
 *
 *   <g [appShiftIn]="muestra" [shiftBy]="paso">…</g>
 *
 * Cada vez que `appShiftIn` avanza (llegó una muestra nueva al final de la serie), el
 * grupo parte desplazado `shiftBy` unidades a la derecha y vuelve a 0: el gráfico "corre"
 * hacia la izquierda en vez de saltar. Solo usa transform. `null` desactiva la animación
 * (gráfico en pausa). Con reduced-motion el gráfico se redibuja sin animar.
 */
@Directive({ selector: '[appShiftIn]', standalone: true })
export class ShiftInDirective implements OnDestroy {
  private readonly el: Element = inject(ElementRef).nativeElement;
  private readonly motion = inject(MotionService);

  /** Contador de muestras; cada incremento dispara el desplazamiento. */
  readonly appShiftIn = input<number | null>(null);
  /** Distancia en unidades del viewBox (lo que avanza el gráfico por muestra). */
  readonly shiftBy = input(0);
  readonly shiftDuration = input(0.6);

  private previo: number | null = null;
  private tween?: { kill(): void };
  private destruida = false;

  constructor() {
    effect(() => {
      const clave = this.appShiftIn();
      untracked(() => this.alCambiar(clave));
    });
  }

  private alCambiar(clave: number | null): void {
    const previo = this.previo;
    this.previo = clave;
    if (clave === null || previo === null || clave <= previo || !this.shiftBy() || this.motion.reducedMotion()) return;

    this.motion.load().then(gsap => {
      if (this.destruida || !gsap) return;
      this.tween?.kill();
      // GSAP aplica el transform de SVG como atributo: x queda en unidades del viewBox.
      this.tween = gsap.fromTo(this.el, { x: this.shiftBy() }, {
        x: 0, duration: this.shiftDuration(), ease: 'power2.out', overwrite: true
      });
    });
  }

  ngOnDestroy(): void {
    this.destruida = true;
    this.tween?.kill();
  }
}
