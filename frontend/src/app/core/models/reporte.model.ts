export type TipoAreaVerde = 'PLAZA' | 'PARQUE' | 'JARDIN';
export type EstadoAreaVerde = 'ACTIVA' | 'EN_MANTENIMIENTO' | 'INACTIVA';

export interface AreaVerde {
  id: number;
  nombre: string;
  ubicacion: string;
  tipo: TipoAreaVerde;
  estado: EstadoAreaVerde;
  /** Reportes nuevos recibidos por evento Pub/Sub (reporte.creado.*). Solo lectura. */
  reportesPendientes?: number;
}

export type CategoriaReporte = 'BASURA' | 'PODA' | 'ILUMINACION' | 'JUEGOS_DANADOS' | 'OTRO';
export type EstadoReporte = 'PENDIENTE' | 'EN_REVISION' | 'EN_MANTENIMIENTO' | 'RESUELTO';

export interface ReporteRequest {
  areaVerdeId: number;
  descripcion: string;
  categoria: CategoriaReporte;
}

export interface ReporteResponse {
  id: number;
  areaVerdeId: number;
  areaVerdeNombre: string;
  ciudadanoNombre: string;
  ciudadanoEmail: string;
  descripcion: string;
  categoria: CategoriaReporte;
  estado: EstadoReporte;
  fechaCreacion: string;
  creadoPor: string;
  mantenimientoId: number | null;
}

export type EstadoMantenimiento = 'PROGRAMADO' | 'EN_CURSO' | 'COMPLETADO';

export interface MantenimientoRequest {
  areaVerdeId: number;
  fechaProgramada: string;
  responsable?: string;
  reporteIds: number[];
}

export interface MantenimientoReporteResumen {
  id: number;
  descripcion: string;
  categoria: string;
}

export interface MantenimientoResponse {
  id: number;
  areaVerdeId: number;
  areaVerdeNombre: string;
  fechaProgramada: string;
  estado: EstadoMantenimiento;
  responsable: string | null;
  reportes: MantenimientoReporteResumen[];
}
