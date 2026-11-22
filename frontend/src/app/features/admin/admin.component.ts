import { CommonModule } from '@angular/common';
import { Component, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { AreaVerdeService } from '../../core/services/area-verde.service';
import { MantenimientoService } from '../../core/services/mantenimiento.service';
import { ReporteService } from '../../core/services/reporte.service';
import { IconComponent } from '../../shared/icon/icon.component';
import { MensajeriaPanelComponent } from './mensajeria-panel/mensajeria-panel.component';
import { AreaVerde, CategoriaReporte, EstadoMantenimiento, EstadoReporte, MantenimientoResponse, ReporteResponse, TipoAreaVerde } from '../../core/models/reporte.model';

import { CountUpDirective } from '../../shared/motion';
@Component({
  selector: 'app-admin',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink, IconComponent, MensajeriaPanelComponent, CountUpDirective],
  templateUrl: './admin.component.html',
  styleUrl: './admin.component.scss'
})
export class AdminComponent implements OnInit {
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

  error = '';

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

  cargarAreasVerdes(): void {
    this.areaVerdeService.listar().subscribe((areas) => (this.areasVerdes = areas));
  }

  cargarMantenimientos(): void {
    this.mantenimientoService.listar().subscribe((mantenimientos) => (this.mantenimientos = mantenimientos));
  }

  cargarReportesPendientes(): void {
    this.reporteService.listarTodos().subscribe((reportes) => {
      this.reportes = reportes;
      this.reportesPendientes = reportes.filter((r) => r.mantenimientoId === null && r.estado !== 'RESUELTO');
    });
  }

  deshabilitarArea(area: AreaVerde): void {
    this.areaVerdeService.deshabilitar(area.id).subscribe({
      next: () => this.cargarAreasVerdes(),
      error: (err) => (this.error = this.mensajeError(err))
    });
  }

  habilitarArea(area: AreaVerde): void {
    this.areaVerdeService.habilitar(area.id).subscribe({
      next: () => this.cargarAreasVerdes(),
      error: (err) => (this.error = this.mensajeError(err))
    });
  }

  crearAreaVerde(): void {
    if (!this.nuevaAreaNombre.trim() || !this.nuevaAreaUbicacion.trim()) {
      return;
    }
    this.areaVerdeService
      .crear({ nombre: this.nuevaAreaNombre, ubicacion: this.nuevaAreaUbicacion, tipo: this.nuevaAreaTipo, estado: 'ACTIVA' })
      .subscribe({
        next: () => {
          this.nuevaAreaNombre = '';
          this.nuevaAreaUbicacion = '';
          this.nuevaAreaTipo = 'PLAZA';
          this.cargarAreasVerdes();
        },
        error: (err) => (this.error = this.mensajeError(err))
      });
  }

  toggleReporteSeleccionado(id: number): void {
    if (this.reportesSeleccionados.has(id)) {
      this.reportesSeleccionados.delete(id);
    } else {
      this.reportesSeleccionados.add(id);
    }
  }

  programarMantenimiento(): void {
    if (!this.mantenimientoAreaId || !this.mantenimientoFecha || this.reportesSeleccionados.size === 0) {
      return;
    }
    this.mantenimientoService
      .programar({
        areaVerdeId: this.mantenimientoAreaId,
        fechaProgramada: this.mantenimientoFecha,
        responsable: this.mantenimientoResponsable || undefined,
        reporteIds: Array.from(this.reportesSeleccionados)
      })
      .subscribe({
        next: () => {
          this.mantenimientoAreaId = null;
          this.mantenimientoFecha = '';
          this.mantenimientoResponsable = '';
          this.reportesSeleccionados.clear();
          this.cargarAreasVerdes();
          this.cargarMantenimientos();
          this.cargarReportesPendientes();
        },
        error: (err) => (this.error = this.mensajeError(err))
      });
  }

  completarMantenimiento(mantenimiento: MantenimientoResponse): void {
    this.mantenimientoService.actualizarEstado(mantenimiento.id, 'COMPLETADO').subscribe({
      next: () => {
        this.cargarAreasVerdes();
        this.cargarMantenimientos();
        this.cargarReportesPendientes();
      },
      error: (err) => (this.error = this.mensajeError(err))
    });
  }

  private mensajeError(err: unknown): string {
    const httpError = err as { status?: number; error?: { message?: string } };
    if (httpError.status === 403) {
      return 'No tenés permiso para esta acción (403).';
    }
    if (httpError.status === 409) {
      return httpError.error?.message ?? 'Conflicto: el área ya está en mantenimiento.';
    }
    return 'Ocurrió un error al comunicarse con el backend.';
  }
}
