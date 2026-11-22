import { CommonModule } from '@angular/common';
import { Component, ElementRef, OnInit, ViewChild, inject } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Observable, Subscription, filter, finalize, switchMap, tap } from 'rxjs';
import { AreaVerdeService } from '../../core/services/area-verde.service';
import { MantenimientoService } from '../../core/services/mantenimiento.service';
import { ReporteService } from '../../core/services/reporte.service';
import { IconComponent } from '../../shared/icon/icon.component';
import { ConfirmacionService, NotificacionesService, mensajeErrorBackend } from '../../shared/feedback';
import { MensajeriaPanelComponent } from './mensajeria-panel/mensajeria-panel.component';
import { AreaVerde, CategoriaReporte, EstadoMantenimiento, EstadoReporte, MantenimientoResponse, ReporteResponse, TipoAreaVerde } from '../../core/models/reporte.model';

import { CountUpDirective } from '../../shared/motion';

const SERVICIO = 'ms-areas';

/** id fijo del toast de error de carga de cada sección del panel. */
const ID_TOAST_CARGA = {
  areas: 'admin-carga-areas',
  mantenimientos: 'admin-carga-mantenimientos',
  reportes: 'admin-carga-reportes'
} as const;

@Component({
  selector: 'app-admin',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink, IconComponent, MensajeriaPanelComponent, CountUpDirective],
  templateUrl: './admin.component.html',
  styleUrl: './admin.component.scss'
})
export class AdminComponent implements OnInit {
  private readonly notificaciones = inject(NotificacionesService);
  private readonly confirmacion = inject(ConfirmacionService);

  @ViewChild('inputNombre') private inputNombre?: ElementRef<HTMLInputElement>;

  areasVerdes: AreaVerde[] = [];
  mantenimientos: MantenimientoResponse[] = [];
  reportes: ReporteResponse[] = [];
  reportesPendientes: ReporteResponse[] = [];

  tipos: TipoAreaVerde[] = ['PLAZA', 'PARQUE', 'JARDIN'];

  private readonly etiquetasEstado: Record<EstadoReporte, string> = {
    PENDIENTE: 'Pendiente', EN_REVISION: 'En revisión',
    EN_MANTENIMIENTO: 'En mantenimiento', RESUELTO: 'Resuelto'
  };
  private readonly etiquetasCategoria: Record<CategoriaReporte, string> = {
    BASURA: 'Basura', PODA: 'Poda', ILUMINACION: 'Iluminación',
    JUEGOS_DANADOS: 'Juegos dañados', OTRO: 'Otro'
  };
  private readonly etiquetasMant: Record<EstadoMantenimiento, string> = {
    PROGRAMADO: 'Programado', EN_CURSO: 'En curso', COMPLETADO: 'Completado'
  };

  private readonly etiquetasArea: Record<string, string> = {
    ACTIVA: 'Activa', EN_MANTENIMIENTO: 'En mantenimiento', INACTIVA: 'Deshabilitada'
  };

  etiquetaEstado(e: string): string { return this.etiquetasEstado[e as EstadoReporte] ?? e; }
  etiquetaCategoria(c: string): string { return this.etiquetasCategoria[c as CategoriaReporte] ?? c; }
  etiquetaMant(e: string): string { return this.etiquetasMant[e as EstadoMantenimiento] ?? e; }
  etiquetaArea(e: string): string { return this.etiquetasArea[e] ?? e; }
  claseBadge(e: string): string { return 'badge-' + e.toLowerCase(); }

  /* ---- Métricas del dashboard ---- */
  get totalReportes(): number { return this.reportes.length; }
  get totalPendientes(): number { return this.reportes.filter(r => r.estado === 'PENDIENTE').length; }
  get totalResueltos(): number { return this.reportes.filter(r => r.estado === 'RESUELTO').length; }
  get areasEnMantenimiento(): number { return this.areasVerdes.filter(a => a.estado === 'EN_MANTENIMIENTO').length; }

  get distribucionEstados(): { estado: EstadoReporte; label: string; total: number; pct: number }[] {
    const estados: EstadoReporte[] = ['PENDIENTE', 'EN_REVISION', 'EN_MANTENIMIENTO', 'RESUELTO'];
    const total = this.reportes.length || 1;
    return estados.map(estado => {
      const t = this.reportes.filter(r => r.estado === estado).length;
      return { estado, label: this.etiquetaEstado(estado), total: t, pct: Math.round((t / total) * 100) };
    });
  }

  nuevaAreaNombre = '';
  nuevaAreaUbicacion = '';
  nuevaAreaTipo: TipoAreaVerde = 'PLAZA';

  mantenimientoAreaId: number | null = null;
  mantenimientoFecha = '';
  mantenimientoResponsable = '';
  reportesSeleccionados = new Set<number>();

  /* ---- Estado de carga y de acciones en curso ---- */
  cargandoAreas = false;
  cargandoMant = false;
  cargandoReportes = false;
  /** Error de la última carga de cada sección: la tabla dice "No se pudo cargar" en vez del estado vacío. */
  errorCargaAreas = false;
  errorCargaMant = false;
  errorCargaReportes = false;

  creandoArea = false;
  guardandoMant = false;
  /** Filas con una acción en curso (deshabilitar/habilitar área, completar mantenimiento). */
  readonly areasEnCurso = new Set<number>();
  readonly mantEnCurso = new Set<number>();

  constructor(
    private areaVerdeService: AreaVerdeService,
    private mantenimientoService: MantenimientoService,
    private reporteService: ReporteService
  ) {}

  ngOnInit(): void {
    this.cargarAreasVerdes();
    this.cargarMantenimientos();
    this.cargarReportesPendientes();
  }

  /*
   * Cargas de cada sección. Si la lista está vacía, el error se ve en línea con su "Reintentar";
   * el toast (id fijo por sección, no se apila) solo aparece cuando la lista ya tiene datos y ese
   * aviso no se muestra, y se cierra con la primera recarga correcta. Una carga nueva cancela la
   * que esté en curso: nunca hay dos en paralelo y gana siempre la más reciente (p. ej. la que
   * sigue a crear o deshabilitar un área).
   */
  private cargaAreas?: Subscription;
  private cargaMant?: Subscription;
  private cargaReportes?: Subscription;

  cargarAreasVerdes(): void {
    this.cargaAreas?.unsubscribe();
    this.cargandoAreas = true;
    this.cargaAreas = this.areaVerdeService.listar().pipe(finalize(() => (this.cargandoAreas = false))).subscribe({
      next: (areas) => {
        this.areasVerdes = areas;
        this.errorCargaAreas = false;
        this.notificaciones.cerrar(ID_TOAST_CARGA.areas);
      },
      error: (err) => {
        this.errorCargaAreas = true;
        if (this.areasVerdes.length > 0) {
          this.avisarErrorCarga(ID_TOAST_CARGA.areas, 'No se pudieron actualizar las áreas verdes', err, () => this.cargarAreasVerdes());
        }
      }
    });
  }

  cargarMantenimientos(): void {
    this.cargaMant?.unsubscribe();
    this.cargandoMant = true;
    this.cargaMant = this.mantenimientoService.listar().pipe(finalize(() => (this.cargandoMant = false))).subscribe({
      next: (mantenimientos) => {
        this.mantenimientos = mantenimientos;
        this.errorCargaMant = false;
        this.notificaciones.cerrar(ID_TOAST_CARGA.mantenimientos);
      },
      error: (err) => {
        this.errorCargaMant = true;
        if (this.mantenimientos.length > 0) {
          this.avisarErrorCarga(ID_TOAST_CARGA.mantenimientos, 'No se pudieron actualizar los mantenimientos', err,
            () => this.cargarMantenimientos());
        }
      }
    });
  }

  cargarReportesPendientes(): void {
    this.cargaReportes?.unsubscribe();
    this.cargandoReportes = true;
    this.cargaReportes = this.reporteService.listarTodos().pipe(finalize(() => (this.cargandoReportes = false))).subscribe({
      next: (reportes) => {
        this.reportes = reportes;
        this.reportesPendientes = reportes.filter((r) => r.mantenimientoId === null && r.estado !== 'RESUELTO');
        this.errorCargaReportes = false;
        this.notificaciones.cerrar(ID_TOAST_CARGA.reportes);
      },
      error: (err) => {
        this.errorCargaReportes = true;
        // El aviso en línea está en la lista de pendientes: se ve solo si esa lista está vacía.
        if (this.reportesPendientes.length > 0) {
          this.avisarErrorCarga(ID_TOAST_CARGA.reportes, 'No se pudieron actualizar los reportes', err,
            () => this.cargarReportesPendientes(), 'ms-reportes');
        }
      }
    });
  }

  /* ---- Áreas verdes ---- */

  /** Acción de alto impacto: pide confirmación antes de deshabilitar. */
  deshabilitarArea(area: AreaVerde): void {
    if (this.areasEnCurso.has(area.id)) return;
    this.confirmacion.confirmar({
      titulo: `Deshabilitar ${area.nombre}`,
      mensaje: 'Los vecinos no podrán reportar en esta área y no se le podrán programar mantenimientos. Puedes volver a habilitarla después.',
      textoConfirmar: 'Deshabilitar',
      peligro: true
    }).pipe(
      filter(Boolean),
      switchMap(() => this.enFila(this.areasEnCurso, area.id, this.areaVerdeService.deshabilitar(area.id).pipe(
        this.notificaciones.seguir({
          cargando: 'Deshabilitando…',
          exito: `${area.nombre} deshabilitada`,
          error: (e) => this.textoError('No se pudo deshabilitar el área', e)
        })
      )))
    ).subscribe({ next: () => this.cargarAreasVerdes(), error: () => undefined });
  }

  habilitarArea(area: AreaVerde): void {
    if (this.areasEnCurso.has(area.id)) return;
    this.enFila(this.areasEnCurso, area.id, this.areaVerdeService.habilitar(area.id).pipe(
      this.notificaciones.seguir({
        cargando: 'Habilitando…',
        exito: `${area.nombre} habilitada`,
        error: (e) => this.textoError('No se pudo habilitar el área', e)
      })
    )).subscribe({ next: () => this.cargarAreasVerdes(), error: () => undefined });
  }

  crearAreaVerde(form?: NgForm): void {
    const nombre = (this.nuevaAreaNombre ?? '').trim();
    const ubicacion = (this.nuevaAreaUbicacion ?? '').trim();
    // "Crear área verde" está deshabilitado con la pista visible mientras falten datos
    // (mismo patrón que "Programar mantenimiento"); esta guarda es solo defensiva.
    if (this.creandoArea || !nombre || !ubicacion) return;
    this.creandoArea = true;
    this.areaVerdeService
      .crear({ nombre, ubicacion, tipo: this.nuevaAreaTipo, estado: 'ACTIVA' })
      .pipe(
        this.notificaciones.seguir({
          cargando: 'Creando área verde…',
          exito: `Área '${nombre}' creada`,
          error: (e) => this.textoError('No se pudo crear el área verde', e)
        }),
        finalize(() => (this.creandoArea = false))
      )
      .subscribe({
        next: () => {
          this.nuevaAreaNombre = '';
          this.nuevaAreaUbicacion = '';
          this.nuevaAreaTipo = 'PLAZA';
          form?.resetForm({ nombre: '', ubicacion: '', tipo: 'PLAZA' });
          this.cargarAreasVerdes();
          // Listo para cargar otra: el foco vuelve al primer campo.
          setTimeout(() => this.inputNombre?.nativeElement.focus());
        },
        error: () => undefined
      });
  }

  /** Lleva el foco al formulario "Nueva área verde" (desde el estado vacío de la tabla). */
  enfocarNuevaArea(): void {
    this.inputNombre?.nativeElement.focus();
  }

  /* ---- Mantenimientos ---- */

  get areasProgramables(): AreaVerde[] {
    return this.areasVerdes.filter(a => a.estado !== 'INACTIVA');
  }

  /** Por qué todavía no se puede programar ('' si está todo completo). */
  get motivoNoProgramable(): string {
    if (this.reportesPendientes.length === 0) {
      return this.cargandoReportes ? 'Cargando reportes pendientes…' : 'No hay reportes pendientes que asignar';
    }
    if (!this.mantenimientoAreaId) {
      return this.areasProgramables.length === 0 && !this.cargandoAreas
        ? 'Habilita un área para programarle mantenimiento'
        : 'Selecciona un área';
    }
    if (!this.mantenimientoFecha) return 'Elige una fecha';
    if (this.reportesSeleccionados.size === 0) return 'Marca al menos un reporte pendiente';
    return '';
  }

  toggleReporteSeleccionado(id: number): void {
    if (this.reportesSeleccionados.has(id)) {
      this.reportesSeleccionados.delete(id);
    } else {
      this.reportesSeleccionados.add(id);
    }
  }

  programarMantenimiento(): void {
    if (this.guardandoMant) return;
    const motivo = this.motivoNoProgramable;
    if (motivo) {
      this.notificaciones.advertencia('No se puede programar todavía', motivo);
      return;
    }
    const areaId = this.mantenimientoAreaId!;
    const area = this.areasVerdes.find(a => a.id === areaId);
    const nombreArea = area?.nombre ?? `el área #${areaId}`;
    const fecha = this.mantenimientoFecha;
    const reporteIds = Array.from(this.reportesSeleccionados);

    this.confirmacion.confirmar({
      titulo: 'Programar mantenimiento',
      mensaje: `Se asignarán ${reporteIds.length} reporte(s) a ${nombreArea} el ${this.fechaLegible(fecha)}, que pasarán a 'En mantenimiento'.`,
      textoConfirmar: 'Programar',
      icono: 'calendar'
    }).pipe(
      filter(Boolean),
      tap(() => (this.guardandoMant = true)),
      switchMap(() => this.mantenimientoService.programar({
        areaVerdeId: areaId,
        fechaProgramada: fecha,
        responsable: this.mantenimientoResponsable || undefined,
        reporteIds
      }).pipe(this.notificaciones.seguir({
        cargando: 'Programando mantenimiento…',
        exito: `Mantenimiento programado para ${nombreArea}`,
        error: (e) => this.textoError('No se pudo programar el mantenimiento', e)
      }))),
      finalize(() => (this.guardandoMant = false))
    ).subscribe({
      next: () => {
        this.mantenimientoAreaId = null;
        this.mantenimientoFecha = '';
        this.mantenimientoResponsable = '';
        this.reportesSeleccionados.clear();
        this.cargarAreasVerdes();
        this.cargarMantenimientos();
        this.cargarReportesPendientes();
      },
      error: () => undefined
    });
  }

  /** Cierra el mantenimiento y resuelve sus reportes en bloque: irreversible, se confirma. */
  completarMantenimiento(mantenimiento: MantenimientoResponse): void {
    if (this.mantEnCurso.has(mantenimiento.id)) return;
    this.confirmacion.confirmar({
      titulo: `Completar mantenimiento #${mantenimiento.id}`,
      mensaje: `Los ${mantenimiento.reportes.length} reporte(s) asociados pasarán a 'Resuelto' y el área volverá a 'Activa'. Esta acción no se puede deshacer.`,
      textoConfirmar: 'Marcar completado',
      peligro: true,
      icono: 'check-circle'
    }).pipe(
      filter(Boolean),
      switchMap(() => this.enFila(this.mantEnCurso, mantenimiento.id,
        this.mantenimientoService.actualizarEstado(mantenimiento.id, 'COMPLETADO').pipe(this.notificaciones.seguir({
          cargando: 'Completando…',
          exito: `Mantenimiento #${mantenimiento.id} completado`,
          error: (e) => this.textoError('No se pudo completar el mantenimiento', e)
        }))))
    ).subscribe({
      next: () => {
        this.cargarAreasVerdes();
        this.cargarMantenimientos();
        this.cargarReportesPendientes();
      },
      error: () => undefined
    });
  }

  /* ---- Utilidades ---- */

  /** Marca la fila como "en curso" mientras dura la petición. */
  private enFila<T>(enCurso: Set<number>, id: number, peticion$: Observable<T>): Observable<T> {
    enCurso.add(id);
    return peticion$.pipe(finalize(() => enCurso.delete(id)));
  }

  private fechaLegible(fecha: string): string {
    const [a, m, d] = fecha.split('-');
    return a && m && d ? `${d}/${m}/${a}` : fecha;
  }

  private textoError(titulo: string, err: unknown, servicio = SERVICIO): string {
    return `${titulo}. ${this.detalleError(err, servicio)}`;
  }

  private avisarErrorCarga(id: string, titulo: string, err: unknown, reintentar: () => void, servicio = SERVICIO): void {
    this.notificaciones.error(titulo, this.detalleError(err, servicio), {
      id,
      accion: { etiqueta: 'Reintentar', alHacer: reintentar }
    });
  }

  /**
   * Detalle legible del error HTTP. mensajeErrorBackend está pensado para Kafka: su texto 503
   * ("Kafka no está disponible") no aplica a ms-areas/ms-reportes, así que ese caso se resuelve aquí.
   */
  private detalleError(err: unknown, servicio: string): string {
    const e = err as { status?: number; error?: { message?: string } } | null;
    if (e?.status === 503) {
      return e.error?.message?.trim() || `${servicio} no está disponible en este momento. Intenta de nuevo en unos minutos.`;
    }
    return mensajeErrorBackend(err, servicio);
  }
}
