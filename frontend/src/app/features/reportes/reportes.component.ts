import { CommonModule } from '@angular/common';
import { Component, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { AuthService } from '../../core/services/auth.service';
import { ReporteService } from '../../core/services/reporte.service';
import { AreaVerdeService } from '../../core/services/area-verde.service';
import { AreaVerde, CategoriaReporte, EstadoReporte, ReporteResponse } from '../../core/models/reporte.model';

@Component({
  selector: 'app-reportes',
  standalone: true,
  imports: [CommonModule, FormsModule],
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

  cargando = false;
  error = '';

  private readonly etiquetasCategoria: Record<CategoriaReporte, string> = {
    BASURA: 'Basura', PODA: 'Poda', ILUMINACION: 'Iluminación',
    JUEGOS_DANADOS: 'Juegos dañados', OTRO: 'Otro'
  };
  private readonly etiquetasEstado: Record<EstadoReporte, string> = {
    PENDIENTE: 'Pendiente', EN_REVISION: 'En revisión',
    EN_MANTENIMIENTO: 'En mantenimiento', RESUELTO: 'Resuelto'
  };

  etiquetaCategoria(c: CategoriaReporte): string { return this.etiquetasCategoria[c] ?? c; }
  etiquetaEstado(e: EstadoReporte): string { return this.etiquetasEstado[e] ?? e; }
  claseBadge(e: EstadoReporte): string { return 'badge-' + e.toLowerCase(); }

  constructor(
    private reporteService: ReporteService,
    private areaVerdeService: AreaVerdeService,
    public auth: AuthService
  ) {}

  ngOnInit(): void {
    this.cargarReportes();
    this.areaVerdeService.listar().subscribe((areas) => (this.areasVerdes = areas));
  }

  get esAdmin(): boolean {
    return this.auth.hasRole('Admin');
  }

  get puedeCrear(): boolean {
    return this.auth.hasRole('Ciudadano');
  }

  cargarReportes(): void {
    this.cargando = true;
    const fuente$ = this.esAdmin ? this.reporteService.listarTodos() : this.reporteService.misReportes();
    fuente$.subscribe({
      next: (reportes) => {
        this.reportes = reportes;
        this.cargando = false;
      },
      error: (err) => {
        this.error = this.mensajeError(err);
        this.cargando = false;
      }
    });
  }

  crearReporte(): void {
    if (!this.nuevaAreaVerdeId || !this.nuevaDescripcion.trim()) {
      return;
    }
    this.reporteService
      .crear({
        areaVerdeId: this.nuevaAreaVerdeId,
        descripcion: this.nuevaDescripcion,
        categoria: this.nuevaCategoria
      })
      .subscribe({
        next: () => {
          this.nuevaAreaVerdeId = null;
          this.nuevaDescripcion = '';
          this.nuevaCategoria = 'BASURA';
          this.cargarReportes();
        },
        error: (err) => (this.error = this.mensajeError(err))
      });
  }

  cambiarEstado(reporte: ReporteResponse, estado: EstadoReporte): void {
    this.reporteService.actualizarEstado(reporte.id, estado).subscribe({
      next: () => this.cargarReportes(),
      error: (err) => (this.error = this.mensajeError(err))
    });
  }

  private mensajeError(err: unknown): string {
    const httpError = err as { status?: number };
    if (httpError.status === 401) {
      return 'Sesión inválida o expirada (401). Volvé a iniciar sesión.';
    }
    if (httpError.status === 403) {
      return 'No tenés permiso para esta acción (403).';
    }
    return 'Ocurrió un error al comunicarse con el backend.';
  }
}
