import { LiveAnnouncer } from '@angular/cdk/a11y';
import { Injectable, InjectionToken, inject } from '@angular/core';
import { MonoTypeOperatorFunction, Observable, defer } from 'rxjs';
import { finalize, tap } from 'rxjs/operators';
import { toast } from 'ngx-sonner';
import { mensajeErrorBackend } from '../../core/services/mensaje-error';

/**
 * Motor de toasts. Por defecto es el `toast` de ngx-sonner; en specs se sustituye
 * con `{ provide: TOAST, useValue: espia }` sin tocar el DOM ni el toaster.
 */
export type MotorToast = typeof toast;
export const TOAST = new InjectionToken<MotorToast>('TOAST', { providedIn: 'root', factory: () => toast });

export type IdNotificacion = string | number;

export interface OpcionesNotificacion {
  /** Milisegundos visibles. Por defecto 4000 (éxito/info) y 6000 (error/advertencia). */
  duracion?: number;
  /** Reutiliza un id para reemplazar un toast existente (p. ej. uno de "cargando"). */
  id?: IdNotificacion;
  /** Botón de acción dentro del toast (p. ej. "Reintentar", "Deshacer"). */
  accion?: { etiqueta: string; alHacer: () => void };
  /** false: no anunciar al lector de pantalla (por defecto se anuncia). */
  anunciar?: boolean;
}

export interface MensajesSeguimiento<T> {
  cargando: string;
  exito: string | ((valor: T) => string);
  /** Texto fijo, función, o se omite para traducir el HttpErrorResponse con mensajeErrorBackend. */
  error?: string | ((error: unknown) => string);
  /** Nombre del servicio para el texto de error por defecto (p. ej. "ms-reportes"). */
  servicio?: string;
}

type Tipo = 'success' | 'error' | 'info' | 'warning';

const DURACION_BREVE = 4000;
const DURACION_LARGA = 6000;

/**
 * Notificaciones no bloqueantes (toasts de ngx-sonner) con anuncio accesible.
 *
 * El toaster se monta una sola vez en app.component.html. Cada aviso también se anuncia con
 * LiveAnnouncer (región viva persistente de la CDK, más fiable que el aria-live de un nodo
 * recién insertado): errores y advertencias en modo "assertive", éxito e info en "polite".
 * El toast nunca roba el foco.
 */
@Injectable({ providedIn: 'root' })
export class NotificacionesService {
  private readonly motor = inject(TOAST);
  private readonly anunciador = inject(LiveAnnouncer);

  exito(titulo: string, detalle?: string, opciones?: OpcionesNotificacion): IdNotificacion {
    return this.mostrar('success', titulo, detalle, opciones);
  }

  error(titulo: string, detalle?: string, opciones?: OpcionesNotificacion): IdNotificacion {
    return this.mostrar('error', titulo, detalle, opciones);
  }

  info(titulo: string, detalle?: string, opciones?: OpcionesNotificacion): IdNotificacion {
    return this.mostrar('info', titulo, detalle, opciones);
  }

  advertencia(titulo: string, detalle?: string, opciones?: OpcionesNotificacion): IdNotificacion {
    return this.mostrar('warning', titulo, detalle, opciones);
  }

  /** Error a partir de un HttpErrorResponse: el detalle sale de mensajeErrorBackend (status 0/400/401/403/404/409/503). */
  errorHttp(titulo: string, error: unknown, servicio = 'el servidor', opciones?: OpcionesNotificacion): IdNotificacion {
    return this.error(titulo, mensajeErrorBackend(error, servicio), opciones);
  }

  /** Toast persistente de "cargando"; luego se reemplaza pasando su id a exito()/error(). */
  cargando(titulo: string, detalle?: string): IdNotificacion {
    this.anunciar(titulo, detalle, 'polite');
    return this.motor.loading(titulo, { description: detalle, duration: Infinity, dismissible: false });
  }

  /** Cierra un toast (o todos si no se indica id). */
  cerrar(id?: IdNotificacion): void {
    this.motor.dismiss(id);
  }

  /**
   * Sigue una promesa: muestra "cargando" y lo reemplaza por éxito o error en el mismo toast.
   * Devuelve la misma promesa (el rechazo se propaga para que el llamador decida).
   */
  promesa<T>(promesa: Promise<T> | (() => Promise<T>), mensajes: MensajesSeguimiento<T>): Promise<T> {
    const id = this.cargando(mensajes.cargando);
    const p = typeof promesa === 'function' ? promesa() : promesa;
    return p.then(
      (valor) => {
        this.exito(this.textoExito(mensajes, valor), undefined, { id });
        return valor;
      },
      (error: unknown) => {
        this.error(this.textoError(mensajes, error), undefined, { id });
        throw error;
      }
    );
  }

  /**
   * Operador RxJS equivalente a promesa(): `obs$.pipe(this.notificaciones.seguir({...}))`.
   * El toast de carga aparece al suscribirse; el éxito se muestra con el primer valor
   * (o al completar sin valores), el error con el error. El error se re-emite.
   */
  seguir<T>(mensajes: MensajesSeguimiento<T>): MonoTypeOperatorFunction<T> {
    return (fuente: Observable<T>) =>
      defer(() => {
        const id = this.cargando(mensajes.cargando);
        let resuelto = false;
        return fuente.pipe(
          tap({
            next: (valor) => {
              if (resuelto) return;
              resuelto = true;
              this.exito(this.textoExito(mensajes, valor), undefined, { id });
            },
            error: (error: unknown) => {
              resuelto = true;
              this.error(this.textoError(mensajes, error), undefined, { id });
            },
            complete: () => {
              if (resuelto) return;
              resuelto = true;
              this.exito(this.textoExito(mensajes, undefined as T), undefined, { id });
            }
          }),
          // Cancelación (unsubscribe antes de resolver): no dejar el "cargando" colgado.
          finalize(() => {
            if (!resuelto) this.cerrar(id);
          })
        );
      });
  }

  private mostrar(tipo: Tipo, titulo: string, detalle?: string, opciones: OpcionesNotificacion = {}): IdNotificacion {
    const urgente = tipo === 'error' || tipo === 'warning';
    if (opciones.anunciar !== false) {
      this.anunciar(titulo, detalle, urgente ? 'assertive' : 'polite');
    }
    return this.motor[tipo](titulo, {
      id: opciones.id,
      description: detalle,
      duration: opciones.duracion ?? (urgente ? DURACION_LARGA : DURACION_BREVE),
      important: urgente,
      dismissible: true,
      action: opciones.accion
        ? { label: opciones.accion.etiqueta, onClick: () => opciones.accion!.alHacer() }
        : undefined
    });
  }

  private anunciar(titulo: string, detalle: string | undefined, modo: 'polite' | 'assertive'): void {
    const texto = detalle ? `${titulo}. ${detalle}` : titulo;
    void this.anunciador.announce(texto, modo);
  }

  private textoExito<T>(mensajes: MensajesSeguimiento<T>, valor: T): string {
    return typeof mensajes.exito === 'function' ? mensajes.exito(valor) : mensajes.exito;
  }

  private textoError<T>(mensajes: MensajesSeguimiento<T>, error: unknown): string {
    if (typeof mensajes.error === 'function') return mensajes.error(error);
    if (typeof mensajes.error === 'string') return mensajes.error;
    return mensajeErrorBackend(error, mensajes.servicio ?? 'el servidor');
  }
}
