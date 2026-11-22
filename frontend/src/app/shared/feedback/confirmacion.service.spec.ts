import { TestBed, fakeAsync, flush } from '@angular/core/testing';
import { ConfirmacionService } from './confirmacion.service';
import { OpcionesConfirmacion } from './confirmacion-dialog.component';

describe('ConfirmacionService', () => {
  let servicio: ConfirmacionService;

  beforeEach(() => {
    TestBed.configureTestingModule({});
    servicio = TestBed.inject(ConfirmacionService);
  });

  afterEach(() => {
    document.querySelectorAll('.cdk-overlay-container').forEach((c) => (c.innerHTML = ''));
  });

  const dialogo = () => document.querySelector<HTMLElement>('[role="alertdialog"]');
  const boton = (sel: string) => document.querySelector<HTMLButtonElement>(sel)!;

  function abrir(peligro: boolean) {
    let respuesta: boolean | undefined;
    servicio
      .confirmar({ titulo: 'Eliminar reporte', mensaje: 'Esta acción no se puede deshacer.', textoConfirmar: 'Eliminar', peligro })
      .subscribe((r) => (respuesta = r));
    flush();
    return () => respuesta;
  }

  it('abre un alertdialog etiquetado por el título y descrito por el mensaje', fakeAsync(() => {
    abrir(true);
    const d = dialogo()!;
    expect(d).toBeTruthy();
    expect(d.getAttribute('aria-modal')).toBe('true');
    expect(document.getElementById(d.getAttribute('aria-labelledby')!)?.textContent).toContain('Eliminar reporte');
    expect(document.getElementById(d.getAttribute('aria-describedby')!)?.textContent).toContain('no se puede deshacer');
    boton('.js-cancelar').click();
    flush();
  }));

  it('con peligro usa btn-danger y pone el foco inicial en Cancelar', fakeAsync(() => {
    abrir(true);
    expect(boton('.js-confirmar').classList).toContain('btn-danger');
    expect(document.activeElement).toBe(boton('.js-cancelar'));
    boton('.js-cancelar').click();
    flush();
  }));

  it('sin peligro usa btn-primary y enfoca Confirmar', fakeAsync(() => {
    abrir(false);
    expect(boton('.js-confirmar').classList).toContain('btn-primary');
    expect(document.activeElement).toBe(boton('.js-confirmar'));
    boton('.js-confirmar').click();
    flush();
  }));

  it('emite true al confirmar y cierra el diálogo', fakeAsync(() => {
    const respuesta = abrir(true);
    boton('.js-confirmar').click();
    flush();
    expect(respuesta()).toBeTrue();
    expect(dialogo()).toBeNull();
  }));

  it('emite false al cancelar', fakeAsync(() => {
    const respuesta = abrir(true);
    boton('.js-cancelar').click();
    flush();
    expect(respuesta()).toBeFalse();
  }));

  it('Escape cancela (emite false)', fakeAsync(() => {
    const respuesta = abrir(true);
    dialogo()!.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', keyCode: 27, bubbles: true }));
    flush();
    expect(respuesta()).toBeFalse();
    expect(dialogo()).toBeNull();
  }));

  it('la papelera solo aparece si se pide o si el botón dice "Eliminar" por defecto', fakeAsync(() => {
    const icono = () => boton('.js-confirmar').querySelector('app-icon');
    const abrirCon = (opciones: Partial<OpcionesConfirmacion>) => {
      servicio.confirmar({ titulo: 't', mensaje: 'm', ...opciones }).subscribe();
      flush();
    };
    const cerrar = () => { boton('.js-cancelar').click(); flush(); };

    abrirCon({ peligro: true, textoConfirmar: 'Cambiar estado' });
    expect(icono()).toBeNull();
    cerrar();

    abrirCon({ peligro: true });
    expect(boton('.js-confirmar').textContent).toContain('Eliminar');
    expect(icono()).not.toBeNull();
    cerrar();

    abrirCon({ peligro: true, textoConfirmar: 'Purgar', iconoConfirmar: 'trash' });
    expect(icono()).not.toBeNull();
    cerrar();
  }));

  it('devuelve el foco al elemento que abrió el diálogo', fakeAsync(() => {
    const disparador = document.createElement('button');
    document.body.appendChild(disparador);
    disparador.focus();

    abrir(true);
    boton('.js-cancelar').click();
    flush();

    expect(document.activeElement).toBe(disparador);
    disparador.remove();
  }));
});
