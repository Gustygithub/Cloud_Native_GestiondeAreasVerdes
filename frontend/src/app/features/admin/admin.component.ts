import { CommonModule } from '@angular/common';
import { Component, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AreaVerdeService } from '../../core/services/area-verde.service';
import { MantenimientoService } from '../../core/services/mantenimiento.service';
import { ReporteService } from '../../core/services/reporte.service';
import { AreaVerde, MantenimientoResponse, ReporteResponse, TipoAreaVerde } from '../../core/models/reporte.model';

@Component({
  selector: 'app-admin',
  standalone: true,
  imports: [CommonModule, FormsModule],
  templateUrl: './admin.component.html',
  styleUrl: './admin.component.scss'
})
export class AdminComponent implements OnInit {
  areasVerdes: AreaVerde[] = [];
  mantenimientos: MantenimientoResponse[] = [];
  reportesPendientes: ReporteResponse[] = [];

  tipos: TipoAreaVerde[] = ['PLAZA', 'PARQUE', 'JARDIN'];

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
      this.reportesPendientes = reportes.filter((r) => r.mantenimientoId === null && r.estado !== 'RESUELTO');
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
