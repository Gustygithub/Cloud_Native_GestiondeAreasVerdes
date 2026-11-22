import { CommonModule } from '@angular/common';
import { Component, ElementRef, OnInit, ViewChild } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { filter, finalize, switchMap } from 'rxjs/operators';
import { IconComponent, NombreIcono } from '../../shared/icon/icon.component';
import { AuthService } from '../../core/services/auth.service';
import { ReporteService } from '../../core/services/reporte.service';
import { AreaVerdeService } from '../../core/services/area-verde.service';
import { AreaVerde, CategoriaReporte, EstadoReporte, ReporteResponse } from '../../core/models/reporte.model';
import { ConfirmacionService, NotificacionesService } from '../../shared/feedback';

/** Límite real del backend (ms-reportes: Reporte.descripcion, @Column(length = 1000)). */
export const MAX_DESCRIPCION = 1000;

/**
 * Traduce un error HTTP de ms-reportes / ms-areas a un texto humano, con tuteo.
 * No se usa mensajeErrorBackend porque su 403 habla del rol Admin y su 503 de Kafka.
 * `accion` completa la frase por defecto: "No pudimos <accion>. Inténtalo en unos minutos."
 */
export function mensajeHumano(err: unknown, accion: string): string {
  const e = (err ?? {}) as { status?: number; message?: string };
  if (e.status === undefined) {
    // Errores del modo demo (Error con mensaje en español) u otros no HTTP.
    return typeof e.message === 'string' && e.message.trim() ? e.message : `No pudimos ${accion}. Inténtalo en unos minutos.`;
  }
  switch (e.status) {
    case 0: return 'No hay conexión. Revisa tu internet e inténtalo de nuevo.';
    case 400: return 'Revisa los campos marcados en el formulario.';
    case 401: return 'Tu sesión expiró. Vuelve a iniciar sesión.';
    case 403: return 'Tu cuenta no tiene permiso para esta acción.';
    case 404: return 'No encontramos el reporte. Puede que ya no exista.';
    case 409: return detalleBackend(err) || 'Esta área verde no admite reportes en este momento.';
    case 503: return 'El servicio no está disponible en este momento. Inténtalo en unos minutos.';
    default: return `No pudimos ${accion}. Inténtalo en unos minutos.`;
  }
}

/** id fijo del toast de error al recargar la lista (no se apila y se cierra al recuperarse). */
const ID_TOAST_ERROR_REPORTES = 'error-reportes';

/** 400 (validación) y 409 (área no disponible): su explicación va junto al campo, no en el toast. */
function esErrorDeCampo(err: unknown): boolean {
  const status = (err as { status?: number } | null)?.status;
  return status === 400 || status === 409;
}

/** `message` del cuerpo ErrorResponse {timestamp, status, error, message}, si viene. */
function detalleBackend(err: unknown): string {
  const cuerpo = (err as { error?: unknown })?.error;
  if (cuerpo && typeof cuerpo === 'object') {
    const m = (cuerpo as { message?: unknown }).message;
    return typeof m === 'string' ? m.trim() : '';
  }
  if (typeof cuerpo === 'string') {
    try {
      const m = (JSON.parse(cuerpo) as { message?: unknown }).message;
      return typeof m === 'string' ? m.trim() : '';
    } catch {
      return '';
    }
  }
  return '';
}

@Component({
  selector: 'app-reportes',
  standalone: true,
  imports: [CommonModule, FormsModule, IconComponent],
  templateUrl: './reportes.component.html',
  styleUrl: './reportes.component.scss'
})
export class ReportesComponent implements OnInit {
  reportes: ReporteResponse[] = [];
  areasVerdes: AreaVerde[] = [];

  nuevaAreaVerdeId: number | null = null;
  nuevaDescripcion = '';
  nuevaCategoria: CategoriaReporte = 'BASURA';
  categorias: CategoriaReporte[] = ['BASURA', 'PODA', 'ILUMINACION', 'JUEGOS_DANADOS', 'OTRO'];
  estados: EstadoReporte[] = ['PENDIENTE', 'EN_REVISION', 'EN_MANTENIMIENTO', 'RESUELTO'];
  readonly maxDescripcion = MAX_DESCRIPCION;

  /** Carga de la lista. errorCarga guarda el motivo en lenguaje humano ('' = sin error). */
  cargando = false;
  errorCarga = '';

  /** Carga de las áreas verdes del formulario. */
  cargandoAreas = false;
  errorAreas = false;

  /** Evita el doble envío del formulario. */
  enviando = false;
  /** Id del reporte cuyo estado se está guardando (solo se deshabilita ese select). */
  actualizandoId: number | null = null;

  /** Errores de validación devueltos por el backend, mostrados junto al campo. */
  errorServidorArea = '';
  errorServidorDesc = '';

  @ViewChild('areaEl') private areaEl?: ElementRef<HTMLSelectElement>;
  @ViewChild('descEl') private descEl?: ElementRef<HTMLTextAreaElement>;

  private readonly etiquetasCategoria: Record<CategoriaReporte, string> = {
    BASURA: 'Basura', PODA: 'Poda', ILUMINACION: 'Iluminación',
    JUEGOS_DANADOS: 'Juegos dañados', OTRO: 'Otro'
  };
  private readonly etiquetasEstado: Record<EstadoReporte, string> = {
    PENDIENTE: 'Pendiente', EN_REVISION: 'En revisión',
    EN_MANTENIMIENTO: 'En mantenimiento', RESUELTO: 'Resuelto'
  };

  private readonly iconosCategoria: Record<CategoriaReporte, NombreIcono> = {
    BASURA: 'trash-bag', PODA: 'scissors', ILUMINACION: 'lightbulb',
    JUEGOS_DANADOS: 'puzzle', OTRO: 'more-horizontal'
  };

  iconoCategoria(c: CategoriaReporte): NombreIcono { return this.iconosCategoria[c] ?? 'more-horizontal'; }
  etiquetaCategoria(c: CategoriaReporte): string { return this.etiquetasCategoria[c] ?? c; }
  etiquetaEstado(e: EstadoReporte): string { return this.etiquetasEstado[e] ?? e; }
  claseBadge(e: EstadoReporte): string { return 'badge-' + e.toLowerCase(); }
  /** Une ids para aria-describedby, descartando los falsos. */
  ids(...partes: (string | false | null | undefined)[]): string { return partes.filter(Boolean).join(' '); }

  constructor(
    private reporteService: ReporteService,
    private areaVerdeService: AreaVerdeService,
    public auth: AuthService,
    private notificaciones: NotificacionesService,
    private confirmacion: ConfirmacionService
  ) {}

  ngOnInit(): void {
    this.cargarReportes();
    // Las áreas solo alimentan el formulario del Ciudadano.
    if (this.puedeCrear) this.cargarAreas();
  }

  get esAdmin(): boolean {
    return this.auth.hasRole('Admin');
  }

  get puedeCrear(): boolean {
    return this.auth.hasRole('Ciudadano');
  }

  /** Motivo por el que no se puede elegir área ni enviar ('' = se puede). */
  get motivoAreas(): string {
    if (this.cargandoAreas) return 'Cargando las áreas verdes…';
    if (this.errorAreas) return 'No pudimos cargar las áreas verdes. Reintenta.';
    if (this.areasVerdes.length === 0) return 'Aún no hay áreas verdes habilitadas.';
    return '';
  }

  /**
   * Con la lista vacía el error se ve en línea (estado vacío con "Reintentar"); el toast solo
   * aparece cuando ya hay reportes en pantalla y ese bloque no se muestra. Tiene id fijo para
   * no apilarse y se cierra en cuanto una recarga sale bien.
   */
  cargarReportes(): void {
    if (this.cargando) return;
    this.cargando = true;
    this.errorCarga = '';
    const fuente$ = this.esAdmin ? this.reporteService.listarTodos() : this.reporteService.misReportes();
    fuente$.subscribe({
      next: (reportes) => {
        this.reportes = reportes;
        this.cargando = false;
        this.notificaciones.cerrar(ID_TOAST_ERROR_REPORTES);
      },
      error: (err) => {
        this.cargando = false;
        this.errorCarga = mensajeHumano(err, 'cargar los reportes');
        if (this.reportes.length > 0) {
          this.notificaciones.error('No pudimos actualizar los reportes', this.errorCarga, {
            id: ID_TOAST_ERROR_REPORTES,
            accion: { etiqueta: 'Reintentar', alHacer: () => this.cargarReportes() }
          });
        }
      }
    });
  }

  /** El error se muestra solo junto al campo "Área verde" (motivoAreas, con su botón "Reintentar"). */
  cargarAreas(): void {
    if (this.cargandoAreas) return;
    this.cargandoAreas = true;
    this.errorAreas = false;
    this.areaVerdeService.listar().subscribe({
      next: (areas) => {
        this.areasVerdes = areas;
        this.cargandoAreas = false;
      },
      error: () => {
        this.cargandoAreas = false;
        this.errorAreas = true;
      }
    });
  }

  /** Desde el estado vacío: lleva al formulario (en móvil queda debajo de la lista). */
  irAlFormulario(): void {
    const el = this.areaEl?.nativeElement;
    if (!el) return;
    const reducido = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;
    el.scrollIntoView?.({ behavior: reducido ? 'auto' : 'smooth', block: 'center' });
    el.focus({ preventScroll: true });
  }

  crearReporte(form?: NgForm): void {
    if (this.enviando) return;
    this.errorServidorArea = '';
    this.errorServidorDesc = '';

    const descripcion = this.nuevaDescripcion.trim();
    const faltaArea = !this.nuevaAreaVerdeId;
    const faltaDesc = !descripcion || descripcion.length > this.maxDescripcion;
    if (faltaArea || faltaDesc || this.motivoAreas) {
      if (this.motivoAreas) {
        this.notificaciones.advertencia('No se puede enviar todavía', this.motivoAreas);
        return;
      }
      // Los errores ya aparecen junto a cada campo (f.submitted, role="alert"): basta con el foco.
      (faltaArea ? this.areaEl : this.descEl)?.nativeElement.focus();
      return;
    }

    this.enviando = true;
    this.reporteService
      .crear({ areaVerdeId: this.nuevaAreaVerdeId!, descripcion, categoria: this.nuevaCategoria })
      .pipe(
        this.notificaciones.seguir({
          cargando: 'Enviando tu reporte…',
          exito: 'Reporte enviado. Te avisaremos cuando cambie su estado.',
          // 400/409 se explican junto al campo (marcarErroresDeCampo): el toast solo dice que no salió.
          error: (e) => (esErrorDeCampo(e) ? 'No se pudo enviar el reporte' : mensajeHumano(e, 'enviar tu reporte'))
        }),
        finalize(() => (this.enviando = false))
      )
      .subscribe({
        next: (creado) => {
          this.nuevaAreaVerdeId = null;
          this.nuevaDescripcion = '';
          this.nuevaCategoria = 'BASURA';
          form?.resetForm({ areaVerde: null, categoria: 'BASURA', descripcion: '' });
          // Se agrega a la lista sin recargarla (evita el parpadeo de "Cargando…").
          if (creado && !this.reportes.some((r) => r.id === creado.id)) {
            this.reportes = [creado, ...this.reportes];
          }
          this.areaEl?.nativeElement.focus();
        },
        error: (err) => this.marcarErroresDeCampo(err)
      });
  }

  /**
   * Cambio de estado (Admin): pide confirmación, guarda solo esa fila y, si se cancela
   * o falla, devuelve el select al estado real (ngModel no revierte el DOM por sí solo).
   */
  cambiarEstado(reporte: ReporteResponse, estado: EstadoReporte, sel?: HTMLSelectElement): void {
    if (estado === reporte.estado || this.actualizandoId !== null) {
      if (sel) sel.value = reporte.estado;
      return;
    }
    const revertir = () => { if (sel) sel.value = reporte.estado; };
    const etiqueta = this.etiquetaEstado(estado);
    this.confirmacion
      .confirmar({
        titulo: `Cambiar estado del reporte #${reporte.id}`,
        mensaje: `Pasará de «${this.etiquetaEstado(reporte.estado)}» a «${etiqueta}». El ciudadano será notificado.`,
        textoConfirmar: 'Cambiar estado',
        peligro: estado === 'RESUELTO'
      })
      .pipe(
        filter((ok) => {
          if (!ok) revertir();
          return ok;
        }),
        switchMap(() => {
          this.actualizandoId = reporte.id;
          return this.reporteService.actualizarEstado(reporte.id, estado).pipe(
            this.notificaciones.seguir({
              cargando: `Actualizando reporte #${reporte.id}…`,
              exito: `Reporte #${reporte.id} marcado como ${etiqueta}`,
              error: (e) => mensajeHumano(e, `actualizar el reporte #${reporte.id}`)
            }),
            finalize(() => {
              this.actualizandoId = null;
              // Al deshabilitarse el select pierde el foco: se devuelve tras reactivarlo.
              if (sel) setTimeout(() => { if (!document.activeElement || document.activeElement === document.body) sel.focus(); });
            })
          );
        })
      )
      .subscribe({
        next: (actualizado) => {
          const nuevo = actualizado ?? { ...reporte, estado };
          this.reportes = this.reportes.map((r) => (r.id === nuevo.id ? nuevo : r));
        },
        error: () => revertir()
      });
  }

  /** 400 (validación) y 409 (área no disponible) se muestran junto al campo afectado. */
  private marcarErroresDeCampo(err: unknown): void {
    const status = (err as { status?: number })?.status;
    const detalle = detalleBackend(err);
    if (status === 400) {
      if (/descripcion/i.test(detalle) || !detalle) {
        this.errorServidorDesc = `La descripción no es válida. Escribe qué pasó (máximo ${this.maxDescripcion} caracteres).`;
      }
      if (/areaVerde/i.test(detalle)) this.errorServidorArea = 'Selecciona un área verde válida.';
      // Validación que no nombra un campo conocido: igual se explica en línea (el toast es genérico).
      if (!this.errorServidorArea && !this.errorServidorDesc) {
        this.errorServidorDesc = 'Revisa los datos del reporte e inténtalo de nuevo.';
      }
    } else if (status === 409) {
      this.errorServidorArea = detalle || 'Esta área verde no admite reportes en este momento.';
    }
    if (this.errorServidorArea) this.areaEl?.nativeElement.focus();
    else if (this.errorServidorDesc) this.descEl?.nativeElement.focus();
  }
}
