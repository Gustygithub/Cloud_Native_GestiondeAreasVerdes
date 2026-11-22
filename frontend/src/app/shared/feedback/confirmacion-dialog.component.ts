import { DIALOG_DATA, DialogRef } from '@angular/cdk/dialog';
import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { IconComponent, NombreIcono } from '../icon/icon.component';

export interface OpcionesConfirmacion {
  titulo: string;
  mensaje: string;
  /** Texto del botón que confirma. Por defecto "Confirmar" (o "Eliminar" si peligro). */
  textoConfirmar?: string;
  /** Texto del botón que cancela. Por defecto "Cancelar". */
  textoCancelar?: string;
  /** Acción destructiva/irreversible: botón rojo y foco inicial en Cancelar. */
  peligro?: boolean;
  /** Ícono del encabezado. Por defecto "alert-octagon" (peligro) o "info". */
  icono?: NombreIcono;
  /**
   * Ícono del botón que confirma. Por defecto ninguno, salvo la papelera cuando el botón dice
   * "Eliminar" (peligro sin textoConfirmar). Debe describir la acción, no solo el riesgo.
   */
  iconoConfirmar?: NombreIcono;
}

/** Datos que recibe el diálogo: las opciones más los ids que enlazan aria-labelledby/-describedby. */
export interface DatosConfirmacion extends OpcionesConfirmacion {
  idTitulo: string;
  idMensaje: string;
}

/**
 * Cuerpo del diálogo de confirmación (lo abre ConfirmacionService con el Dialog de la CDK,
 * que aporta role="alertdialog", trampa de foco, Escape y devolución del foco).
 * Cierra con true (confirmar) o false (cancelar); Escape y clic en el fondo cierran con undefined.
 */
@Component({
  selector: 'app-confirmacion-dialog',
  standalone: true,
  imports: [IconComponent],
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="confirmacion" [class.peligro]="datos.peligro">
      <div class="encabezado">
        <span class="icono" aria-hidden="true">
          <app-icon [name]="icono" [size]="22" />
        </span>
        <h2 class="titulo" [id]="datos.idTitulo">{{ datos.titulo }}</h2>
      </div>
      <p class="mensaje" [id]="datos.idMensaje">{{ datos.mensaje }}</p>
      <div class="acciones">
        <button type="button" class="btn btn-outline js-cancelar" (click)="cerrar(false)">
          {{ datos.textoCancelar || 'Cancelar' }}
        </button>
        <button type="button" class="btn js-confirmar"
                [class.btn-danger]="datos.peligro" [class.btn-primary]="!datos.peligro"
                (click)="cerrar(true)">
          @if (iconoConfirmar; as nombre) { <app-icon [name]="nombre" [size]="18" /> }
          {{ textoConfirmar }}
        </button>
      </div>
    </div>
  `,
  styles: `
    :host { display: block; }
    .confirmacion {
      background: var(--surface);
      border: 1px solid var(--line);
      border-radius: var(--radius);
      box-shadow: var(--shadow-lg);
      padding: var(--space-5);
      width: min(440px, calc(100vw - 2 * var(--space-4)));
      max-height: calc(100dvh - 2 * var(--space-4));
      overflow-y: auto;
      animation: confirmacion-entrada var(--dur) var(--ease-out) both;
    }
    .encabezado { display: flex; align-items: center; gap: var(--space-3); margin-bottom: var(--space-3); }
    .icono {
      display: grid; place-items: center; flex-shrink: 0;
      width: 40px; height: 40px; border-radius: 50%;
      background: var(--green-100); color: var(--green-700);
    }
    .peligro .icono { background: var(--st-error-bg); color: var(--color-destructive); }
    .titulo { font-size: 1.15rem; margin: 0; }
    .mensaje { margin: 0 0 var(--space-5); color: var(--muted); line-height: 1.55; }
    .acciones { display: flex; justify-content: flex-end; gap: var(--space-3); flex-wrap: wrap; }
    .acciones .btn { min-height: 44px; }
    @media (max-width: 480px) {
      .acciones { flex-direction: column-reverse; }
      .acciones .btn { width: 100%; }
    }
    @keyframes confirmacion-entrada { from { opacity: 0; transform: translateY(8px) scale(.98); } }
  `
})
export class ConfirmacionDialogComponent {
  readonly datos = inject<DatosConfirmacion>(DIALOG_DATA);
  private readonly ref = inject<DialogRef<boolean>>(DialogRef);

  get icono(): NombreIcono {
    return this.datos.icono ?? (this.datos.peligro ? 'alert-octagon' : 'info');
  }

  get iconoConfirmar(): NombreIcono | null {
    if (this.datos.iconoConfirmar) return this.datos.iconoConfirmar;
    return this.datos.peligro && !this.datos.textoConfirmar ? 'trash' : null;
  }

  get textoConfirmar(): string {
    return this.datos.textoConfirmar || (this.datos.peligro ? 'Eliminar' : 'Confirmar');
  }

  cerrar(confirmado: boolean): void {
    this.ref.close(confirmado);
  }
}
