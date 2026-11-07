import { AfterViewInit, Directive, ElementRef, OnDestroy, inject, input } from '@angular/core';
import { CON_MOVIMIENTO, MotionService } from './motion.service';

/** Clase global (styles.scss) que oculta el elemento mientras GSAP carga, para que no "parpadee". */
export const CLASE_PENDIENTE = 'reveal-pending';

/**
 * Revela un bloque con un fundido + desplazamiento corto (solo opacity/transform).
 *
 *   <ol appReveal>…</ol>                 hijos escalonados al entrar al viewport (ScrollTrigger)
 *   <div appReveal="load">…</div>        hijos escalonados al montar (hero)
 *   <div appReveal="load" [revealChildren]="false">  el elemento completo
 *
 * Con reduced-motion no oculta nada: el contenido se ve en su estado final desde el
 * primer frame. Las animaciones viven en un `gsap.matchMedia()`, así que si el usuario
 * cambia la preferencia a mitad de camino GSAP las revierte, y `revert()` en
 * ngOnDestroy limpia tweens y ScrollTriggers.
 */
@Directive({ selector: '[appReveal]', standalone: true })
export class RevealDirective implements AfterViewInit, OnDestroy {
  private readonly el: HTMLElement = inject(ElementRef).nativeElement;
  private readonly motion = inject(MotionService);

  /** 'load' = al montar; '' o 'scroll' = al entrar al viewport. */
  readonly appReveal = input<'' | 'load' | 'scroll'>('');
  /** true: anima los hijos con escalonado; false: el elemento completo. */
  readonly revealChildren = input(true);
  readonly revealDelay = input(0);
  readonly revealStagger = input(0.08);
  readonly revealY = input(24);

  private mm?: { revert(): void };
  private destruida = false;

  ngAfterViewInit(): void {
    if (this.motion.reducedMotion()) return;
    const alScroll = this.appReveal() !== 'load';
    this.el.classList.add(CLASE_PENDIENTE);

    this.motion.load({ scroll: alScroll }).then(gsap => {
      if (this.destruida) return;
      if (!gsap) { this.el.classList.remove(CLASE_PENDIENTE); return; }

      const mm = gsap.matchMedia();
      this.mm = mm;
      mm.add(CON_MOVIMIENTO, () => {
        const objetivos = this.revealChildren() ? Array.from(this.el.children) : this.el;
        // gsap.from() aplica el estado inicial en el acto, antes de quitar la clase: sin parpadeo.
        gsap.from(objetivos, {
          opacity: 0,
          y: this.revealY(),
          duration: 0.5,
          ease: 'power2.out',
          delay: this.revealDelay(),
          stagger: this.revealChildren() ? this.revealStagger() : 0,
          clearProps: 'opacity,transform',
          scrollTrigger: alScroll ? { trigger: this.el, start: 'top 85%', once: true } : undefined
        });
      }, this.el);
      // Si la preferencia cambió mientras cargaba, mm.add no corre: igual se muestra el contenido.
      this.el.classList.remove(CLASE_PENDIENTE);
    });
  }

  ngOnDestroy(): void {
    this.destruida = true;
    this.mm?.revert();
  }
}
