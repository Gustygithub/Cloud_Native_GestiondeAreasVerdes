import { DestroyRef, Directive, ElementRef, afterNextRender, inject } from '@angular/core';

/**
 * Ajustes de accesibilidad sobre <ngx-sonner-toaster> (ngx-sonner no permite configurarlos):
 * - Traduce al español los aria-label fijos en inglés ("Notifications alt+T", "Close toast").
 * - Quita la región viva de cada toast (aria-live, aria-atomic y role="status", que ya es una
 *   región viva "polite" implícita): el anuncio lo hace NotificacionesService con el
 *   LiveAnnouncer de la CDK, así el lector de pantalla no lee dos veces el mismo aviso.
 */
@Directive({
  selector: 'ngx-sonner-toaster[appToasterAccesible]',
  standalone: true
})
export class ToasterAccesibleDirective {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  constructor() {
    const destroyRef = inject(DestroyRef);
    afterNextRender(() => {
      if (typeof MutationObserver === 'undefined') return;
      const raiz = this.host.nativeElement;
      const observador = new MutationObserver(() => this.ajustar(raiz));
      observador.observe(raiz, {
        subtree: true,
        childList: true,
        attributes: true,
        attributeFilter: ['aria-label', 'aria-live', 'aria-atomic', 'role']
      });
      this.ajustar(raiz);
      destroyRef.onDestroy(() => observador.disconnect());
    });
  }

  private ajustar(raiz: HTMLElement): void {
    const seccion = raiz.querySelector('section[aria-label^="Notifications"]');
    if (seccion) {
      const atajo = (seccion.getAttribute('aria-label') ?? '').replace(/^Notifications\s*/, '').trim();
      seccion.setAttribute('aria-label', atajo ? `Notificaciones (${atajo})` : 'Notificaciones');
    }
    raiz.querySelectorAll('[data-close-button]').forEach((b) => this.fijar(b, 'aria-label', 'Cerrar notificación'));
    raiz.querySelectorAll('[data-sonner-toast]').forEach((t) => {
      if (t.hasAttribute('aria-live')) t.removeAttribute('aria-live');
      if (t.hasAttribute('aria-atomic')) t.removeAttribute('aria-atomic');
      if (t.hasAttribute('role')) t.removeAttribute('role');
    });
  }

  private fijar(el: Element | null, atributo: string, valor: string): void {
    if (el && el.getAttribute(atributo) !== valor) {
      el.setAttribute(atributo, valor);
    }
  }
}
