import { CUSTOM_ELEMENTS_SCHEMA, Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ToasterAccesibleDirective } from './toaster-accesible.directive';

/** Imita el marcado de ngx-sonner: <section> con aria-label en inglés y <li> con región viva propia. */
@Component({
  standalone: true,
  imports: [ToasterAccesibleDirective],
  schemas: [CUSTOM_ELEMENTS_SCHEMA],
  template: `<ngx-sonner-toaster appToasterAccesible><section aria-label="Notifications alt+T"><ol></ol></section></ngx-sonner-toaster>`
})
class AnfitrionComponent {}

describe('ToasterAccesibleDirective', () => {
  const esperarObservador = () => new Promise((r) => setTimeout(r));

  function agregarToast(raiz: HTMLElement): HTMLElement {
    const li = document.createElement('li');
    li.setAttribute('data-sonner-toast', '');
    li.setAttribute('aria-live', 'assertive');
    li.setAttribute('aria-atomic', 'true');
    li.setAttribute('role', 'status');
    const cerrar = document.createElement('button');
    cerrar.setAttribute('data-close-button', '');
    cerrar.setAttribute('aria-label', 'Close toast');
    li.appendChild(cerrar);
    raiz.querySelector('ol')!.appendChild(li);
    return li;
  }

  it('traduce las etiquetas y quita la región viva del toast (role, aria-live, aria-atomic)', async () => {
    const fixture = TestBed.createComponent(AnfitrionComponent);
    fixture.detectChanges();
    await fixture.whenStable();
    const raiz = fixture.nativeElement as HTMLElement;

    expect(raiz.querySelector('section')!.getAttribute('aria-label')).toBe('Notificaciones (alt+T)');

    const li = agregarToast(raiz);
    await esperarObservador();
    expect(li.hasAttribute('role')).toBeFalse();
    expect(li.hasAttribute('aria-live')).toBeFalse();
    expect(li.hasAttribute('aria-atomic')).toBeFalse();
    expect(li.querySelector('[data-close-button]')!.getAttribute('aria-label')).toBe('Cerrar notificación');

    // Si sonner vuelve a ponerlos (p. ej. al pasar de "cargando" a error), se quitan otra vez.
    li.setAttribute('aria-live', 'polite');
    li.setAttribute('role', 'status');
    await esperarObservador();
    expect(li.hasAttribute('aria-live')).toBeFalse();
    expect(li.hasAttribute('role')).toBeFalse();
  });
});
