import { CommonModule } from '@angular/common';
import { Component, OnInit } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { IconComponent, NombreIcono } from '../../shared/icon/icon.component';
import { AuthService } from '../../core/services/auth.service';
import { ReporteService } from '../../core/services/reporte.service';
import { AreaVerdeService } from '../../core/services/area-verde.service';
import { AreaVerde, CategoriaReporte, EstadoReporte, ReporteResponse } from '../../core/models/reporte.model';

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

  private readonly iconosCategoria: Record<CategoriaReporte, NombreIcono> = {
    BASURA: 'trash-bag', PODA: 'scissors', ILUMINACION: 'lightbulb',
    JUEGOS_DANADOS: 'puzzle', OTRO: 'more-horizontal'
  };

  /** Mensaje de confirmación tras crear un reporte (se anuncia con role="status"). */
  mensajeOk = '';

  iconoCategoria(c: CategoriaReporte): NombreIcono { return this.iconosCategoria[c] ?? 'more-horizontal'; }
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
        this.mensajeOk = '';
        this.cargando = false;
      }
    });
  }

  crearReporte(form?: NgForm): void {
    this.mensajeOk = '';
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
          form?.resetForm({ areaVerde: null, categoria: 'BASURA', descripcion: '' });
          this.error = '';
          this.mensajeOk = 'Reporte enviado. Te avisaremos cuando cambie su estado.';
          this.cargarReportes();
        },
        error: (err) => this.mostrarError(err)
      });
  }

  cambiarEstado(reporte: ReporteResponse, estado: EstadoReporte): void {
    this.reporteService.actualizarEstado(reporte.id, estado).subscribe({
      next: () => this.cargarReportes(),
      error: (err) => this.mostrarError(err)
    });
  }

  private mostrarError(err: unknown): void {
    this.error = this.mensajeError(err);
    this.mensajeOk = '';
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
