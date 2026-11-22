import { Dialog } from '@angular/cdk/dialog';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { map, take } from 'rxjs/operators';
import { ConfirmacionDialogComponent, DatosConfirmacion, OpcionesConfirmacion } from './confirmacion-dialog.component';

let siguienteId = 0;

/**
 * Confirmaciones modales accesibles (reemplazo de window.confirm).
 *
 *   this.confirmacion.confirmar({ titulo: 'Eliminar reporte', mensaje: '...', peligro: true })
 *     .pipe(filter(Boolean), switchMap(() => this.api.eliminar(id)))
 *     .subscribe(...);
 *
 * Emite una sola vez: true si se confirma; false si se cancela (botón, Escape o clic fuera).
 */
@Injectable({ providedIn: 'root' })
export class ConfirmacionService {
  private readonly dialog = inject(Dialog);

  confirmar(opciones: OpcionesConfirmacion): Observable<boolean> {
    const n = ++siguienteId;
    const datos: DatosConfirmacion = {
      ...opciones,
      idTitulo: `confirmacion-titulo-${n}`,
      idMensaje: `confirmacion-mensaje-${n}`
    };

    const ref = this.dialog.open<boolean, DatosConfirmacion, ConfirmacionDialogComponent>(ConfirmacionDialogComponent, {
      data: datos,
      role: 'alertdialog',
      ariaModal: true,
      ariaLabelledBy: datos.idTitulo,
      ariaDescribedBy: datos.idMensaje,
      // Acción destructiva: el foco empieza en la opción segura.
      autoFocus: opciones.peligro ? '.js-cancelar' : '.js-confirmar',
      restoreFocus: true,
      closeOnNavigation: true,
      backdropClass: 'dialogo-fondo',
      panelClass: 'dialogo-panel'
    });

    return ref.closed.pipe(
      take(1),
      map((resultado) => resultado === true)
    );
  }
}
