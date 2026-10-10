import { CommonModule } from '@angular/common';
import { Component, OnInit } from '@angular/core';
import { forkJoin } from 'rxjs';
import { EstadoCola, EstadoMensajeria, MensajeDlq } from '../../../core/models/mensajeria.model';
import { MensajeriaService } from '../../../core/services/mensajeria.service';

/** Sección "Mensajería" del Panel Admin: estado de colas, DLQ y simulación de fallas. */
@Component({
  selector: 'app-mensajeria-panel',
  standalone: true,
  imports: [CommonModule],
  templateUrl: './mensajeria-panel.component.html',
  styleUrl: './mensajeria-panel.component.scss'
})
export class MensajeriaPanelComponent implements OnInit {
  estado: EstadoMensajeria | null = null;
  mensajesDlq: MensajeDlq[] = [];

  /** El toggle solo se muestra si el endpoint existe (perfil "local" del backend). */
  simulacionDisponible = false;
  simulacionActiva = false;

  cargando = false;
  ocupado = false;
  info = '';
  error = '';

  private readonly etiquetasMotivo: Record<string, string> = {
    rejected: 'Rechazado', expired: 'Expirado (TTL)', maxlen: 'Cola llena'
  };

  constructor(private mensajeriaService: MensajeriaService) {}

  ngOnInit(): void {
    this.actualizar();
    this.mensajeriaService.estadoSimulacion().subscribe({
      next: (s) => { this.simulacionDisponible = true; this.simulacionActiva = s.activo; },
      error: () => (this.simulacionDisponible = false)
    });
  }

  actualizar(): void {
    this.cargando = true;
    this.error = '';
    forkJoin({ estado: this.mensajeriaService.estado(), dlq: this.mensajeriaService.listarDlq(20) }).subscribe({
      next: ({ estado, dlq }) => {
        this.estado = estado;
        this.mensajesDlq = dlq;
        this.cargando = false;
      },
      error: (err) => {
        this.error = this.mensajeError(err);
        this.cargando = false;
      }
    });
  }

  reprocesarTodos(): void {
    this.ocupado = true;
    this.mensajeriaService.reprocesar().subscribe({
      next: (r) => {
        this.info = `${r.reprocesados} mensaje(s) reprocesado(s)` + (r.omitidos ? `, ${r.omitidos} quedaron en la DLQ (ver log [DLQ]).` : '.');
        this.ocupado = false;
        this.actualizar();
      },
      error: (err) => { this.error = this.mensajeError(err); this.ocupado = false; }
    });
  }

  purgar(): void {
    const total = this.cantidadDlq;
    if (!confirm(`¿Eliminar definitivamente ${total} mensaje(s) de la DLQ? Esta acción no se puede deshacer.`)) {
      return;
    }
    this.ocupado = true;
    this.mensajeriaService.purgar().subscribe({
      next: (r) => {
        this.info = `${r.eliminados} mensaje(s) eliminado(s) de la DLQ.`;
        this.ocupado = false;
        this.actualizar();
      },
      error: (err) => { this.error = this.mensajeError(err); this.ocupado = false; }
    });
  }

  toggleSimulacion(): void {
    this.mensajeriaService.simularFalla(!this.simulacionActiva).subscribe({
      next: (s) => {
        this.simulacionActiva = s.activo;
        this.info = s.activo
          ? 'Falla simulada ACTIVA: los mensajes de reportes irán a la DLQ tras 3 intentos.'
          : 'Falla simulada desactivada: ya se puede reprocesar la DLQ.';
      },
      error: (err) => (this.error = this.mensajeError(err))
    });
  }

  /* ---- Presentación ---- */

  get colasTrabajo(): EstadoCola[] { return this.estado?.colas ?? []; }

  /** Cantidad real de la DLQ (la tabla muestra como máximo 20). */
  get cantidadDlq(): number {
    return this.estado?.colas.find(c => c.tipo === 'dlq')?.mensajes ?? this.mensajesDlq.length;
  }

  tieneAlerta(cola: EstadoCola): boolean {
    return (this.estado?.alertas ?? []).some(a => a.includes(cola.nombre) || (cola.tipo === 'dlq' && a.includes('DLQ')));
  }

  origen(m: MensajeDlq): string { return m.xDeath[0]?.queue ?? '—'; }
  motivo(m: MensajeDlq): string { const r = m.xDeath[0]?.reason; return r ? (this.etiquetasMotivo[r] ?? r) : '—'; }
  claseMotivo(m: MensajeDlq): string { return 'motivo-' + (m.xDeath[0]?.reason ?? 'desconocido'); }
  intentos(m: MensajeDlq): number { return m.xDeath.reduce((total, x) => total + (x.count ?? 0), 0); }
  fecha(m: MensajeDlq): string | null { return m.xDeath[0]?.time ?? null; }

  /** Resumen legible del body: para eventos de mantenimiento, sus datos clave. */
  resumen(m: MensajeDlq): string {
    const b = m.body as Record<string, unknown> | null;
    if (b && typeof b === 'object' && 'mantenimientoId' in b) {
      const reportes = Array.isArray(b['reporteIds']) ? (b['reporteIds'] as unknown[]).join(', ') : '—';
      return `Mantenimiento #${b['mantenimientoId']} · ${b['estado'] ?? '?'} · reportes ${reportes}`;
    }
    const texto = typeof m.body === 'string' ? m.body : JSON.stringify(m.body);
    return texto.length > 90 ? texto.slice(0, 90) + '…' : texto;
  }

  private mensajeError(err: unknown): string {
    const httpError = err as { status?: number; error?: { message?: string } };
    if (httpError.status === 403) return 'No tenés permiso para administrar la mensajería (403).';
    if (httpError.status === 503) return httpError.error?.message ?? 'El broker RabbitMQ no está disponible.';
    return 'Ocurrió un error al comunicarse con el servicio de reportes.';
  }
}
