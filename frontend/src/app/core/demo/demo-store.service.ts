import { Injectable } from '@angular/core';
import { Observable, of } from 'rxjs';
import { delay } from 'rxjs/operators';
import {
  AreaVerde, CategoriaReporte, EstadoMantenimiento, EstadoReporte,
  MantenimientoRequest, MantenimientoResponse, ReporteRequest, ReporteResponse
} from '../models/reporte.model';

/**
 * Almacén de datos EN MEMORIA para el modo demo (environment.demo === true).
 * Replica el comportamiento del backend real (estados, relaciones y reglas de
 * negocio) para poder probar toda la app sin Azure ni base de datos.
 * No se usa cuando el modo demo está apagado.
 */
@Injectable({ providedIn: 'root' })
export class DemoStoreService {
  private areas: AreaVerde[] = [
    { id: 1, nombre: 'Plaza Ñuñoa', ubicacion: 'Av. Irarrázaval 1234', tipo: 'PLAZA', estado: 'ACTIVA' },
    { id: 2, nombre: 'Parque Bustamante', ubicacion: 'Av. Bustamante s/n', tipo: 'PARQUE', estado: 'ACTIVA' },
    { id: 3, nombre: 'Jardín Japonés', ubicacion: 'Parque Metropolitano', tipo: 'JARDIN', estado: 'EN_MANTENIMIENTO' },
    { id: 4, nombre: 'Plaza Brasil', ubicacion: 'Barrio Brasil, Santiago', tipo: 'PLAZA', estado: 'ACTIVA' }
  ];

  private reportes: ReporteResponse[] = [
    this.nuevoReporte(1, 'Basura acumulada junto a los juegos', 'BASURA', 'PENDIENTE', 'ciudadano@demo.cl', 'Ana Ciudadana'),
    this.nuevoReporte(2, 'Árboles necesitan poda urgente', 'PODA', 'EN_REVISION', 'ciudadano@demo.cl', 'Ana Ciudadana'),
    this.nuevoReporte(1, 'Luminaria del sector norte quemada', 'ILUMINACION', 'PENDIENTE', 'otro@demo.cl', 'Luis Vecino'),
    this.nuevoReporte(3, 'Resbalín roto en zona infantil', 'JUEGOS_DANADOS', 'RESUELTO', 'otro@demo.cl', 'Luis Vecino'),
    this.nuevoReporte(4, 'Bancas rayadas con grafiti', 'OTRO', 'PENDIENTE', 'ciudadano@demo.cl', 'Ana Ciudadana')
  ];

  private mantenimientos: MantenimientoResponse[] = [];

  private secReporte = 100;
  private secArea = 100;
  private secMant = 100;

  private nuevoReporte(
    areaVerdeId: number, descripcion: string, categoria: CategoriaReporte,
    estado: EstadoReporte, email: string, nombre: string
  ): ReporteResponse {
    const area = this.areas?.find(a => a.id === areaVerdeId);
    return {
      id: (this.secReporte = (this.secReporte ?? 0) + 1),
      areaVerdeId,
      areaVerdeNombre: area?.nombre ?? 'Área ' + areaVerdeId,
      ciudadanoNombre: nombre,
      ciudadanoEmail: email,
      descripcion,
      categoria,
      estado,
      fechaCreacion: new Date().toISOString().slice(0, 10),
      creadoPor: email,
      mantenimientoId: null
    };
  }

  /* ---------- Áreas verdes ---------- */
  listarAreas(esAdmin = true): Observable<AreaVerde[]> {
    // El Ciudadano no ve las áreas deshabilitadas (RF03); el Admin ve todas.
    const visibles = esAdmin ? this.areas : this.areas.filter(a => a.estado !== 'INACTIVA');
    return of([...visibles]).pipe(delay(120));
  }

  cambiarHabilitacionArea(id: number, habilitar: boolean): Observable<AreaVerde> {
    const area = this.areas.find(a => a.id === id);
    if (area) { area.estado = habilitar ? 'ACTIVA' : 'INACTIVA'; }
    return of(area as AreaVerde).pipe(delay(120));
  }

  crearArea(parcial: Partial<AreaVerde>): Observable<AreaVerde> {
    const area: AreaVerde = {
      id: ++this.secArea,
      nombre: parcial.nombre ?? 'Sin nombre',
      ubicacion: parcial.ubicacion ?? '',
      tipo: parcial.tipo ?? 'PLAZA',
      estado: parcial.estado ?? 'ACTIVA'
    };
    this.areas.push(area);
    return of(area).pipe(delay(120));
  }

  /* ---------- Reportes ---------- */
  listarReportes(): Observable<ReporteResponse[]> {
    return of([...this.reportes]).pipe(delay(120));
  }

  misReportes(email: string): Observable<ReporteResponse[]> {
    return of(this.reportes.filter(r => r.ciudadanoEmail === email)).pipe(delay(120));
  }

  crearReporte(req: ReporteRequest, email: string, nombre: string): Observable<ReporteResponse> {
    const r = this.nuevoReporte(req.areaVerdeId, req.descripcion, req.categoria, 'PENDIENTE', email, nombre);
    this.reportes.unshift(r);
    return of(r).pipe(delay(120));
  }

  actualizarEstadoReporte(id: number, estado: EstadoReporte): Observable<ReporteResponse> {
    const r = this.reportes.find(x => x.id === id);
    if (r) { r.estado = estado; }
    return of(r as ReporteResponse).pipe(delay(120));
  }

  /* ---------- Mantenimientos ---------- */
  listarMantenimientos(): Observable<MantenimientoResponse[]> {
    return of([...this.mantenimientos]).pipe(delay(120));
  }

  programarMantenimiento(req: MantenimientoRequest): Observable<MantenimientoResponse> {
    const area = this.areas.find(a => a.id === req.areaVerdeId);
    if (area) { area.estado = 'EN_MANTENIMIENTO'; }

    const asociados = this.reportes.filter(r => req.reporteIds.includes(r.id));
    asociados.forEach(r => { r.estado = 'EN_MANTENIMIENTO'; });

    const m: MantenimientoResponse = {
      id: ++this.secMant,
      areaVerdeId: req.areaVerdeId,
      areaVerdeNombre: area?.nombre ?? 'Área ' + req.areaVerdeId,
      fechaProgramada: req.fechaProgramada,
      estado: 'PROGRAMADO',
      responsable: req.responsable ?? null,
      reportes: asociados.map(r => ({ id: r.id, descripcion: r.descripcion, categoria: r.categoria }))
    };
    asociados.forEach(r => { r.mantenimientoId = m.id; });
    this.mantenimientos.unshift(m);
    return of(m).pipe(delay(120));
  }

  actualizarEstadoMantenimiento(id: number, estado: EstadoMantenimiento): Observable<MantenimientoResponse> {
    const m = this.mantenimientos.find(x => x.id === id);
    if (m) {
      m.estado = estado;
      if (estado === 'COMPLETADO') {
        const area = this.areas.find(a => a.id === m.areaVerdeId);
        if (area) { area.estado = 'ACTIVA'; }
        m.reportes.forEach(mr => {
          const r = this.reportes.find(x => x.id === mr.id);
          if (r) { r.estado = 'RESUELTO'; }
        });
      }
    }
    return of(m as MantenimientoResponse).pipe(delay(120));
  }
}
