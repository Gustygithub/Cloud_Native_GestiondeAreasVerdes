import { CommonModule } from '@angular/common';
import { Component, OnInit } from '@angular/core';
import { forkJoin, of } from 'rxjs';
import { catchError, map, switchMap, tap } from 'rxjs/operators';
import { EstadoCola, EstadoMensajeria, MensajeDlq, OutboxEvento, OutboxResumen, ServicioOutbox } from '../../../core/models/mensajeria.model';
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
  /** Conteo de GET /dlq/count (null hasta la primera carga). */
  conteoDlq: number | null = null;
  mensajesDlq: MensajeDlq[] = [];

  /** Outbox de cada microservicio; resumen null = ese servicio no respondió. */
  outboxes: { servicio: ServicioOutbox; resumen: OutboxResumen | null }[] = [];
  readonly serviciosOutbox: ServicioOutbox[] = ['ms-areas', 'ms-reportes'];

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
    this.cargarOutbox();
    this.cargando = true;
    this.error = '';
    // Primero estado y conteo; recién después la lista. La inspección de la DLQ saca los mensajes
    // de la cola por un momento: si se pidiera en paralelo, el conteo podría leer 0.
    forkJoin({ estado: this.mensajeriaService.estado(), conteo: this.mensajeriaService.contarDlq() }).pipe(
      tap(({ estado, conteo }) => {
        this.estado = estado;
        this.conteoDlq = conteo.mensajes;
      }),
      switchMap(() => this.mensajeriaService.listarDlq(20))
    ).subscribe({
      next: (dlq) => {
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

  cargarOutbox(): void {
    forkJoin(this.serviciosOutbox.map(servicio =>
      this.mensajeriaService.outbox(servicio).pipe(
        map(resumen => ({ servicio, resumen })),
        catchError(() => of({ servicio, resumen: null as OutboxResumen | null }))
      )
    )).subscribe(outboxes => (this.outboxes = outboxes));
  }

  reintentarFallidosOutbox(): void {
    const conFallidos = this.outboxes.filter(o => (o.resumen?.conteo.FALLIDO ?? 0) > 0);
    if (conFallidos.length === 0) return;
    this.ocupado = true;
    forkJoin(conFallidos.map(o => this.mensajeriaService.reintentarFallidosOutbox(o.servicio).pipe(
      catchError(() => of({ reintentados: 0 }))
    ))).subscribe(resultados => {
      const total = resultados.reduce((suma, r) => suma + r.reintentados, 0);
      this.info = `${total} evento(s) FALLIDO del outbox volvieron a PENDIENTE.`;
      this.ocupado = false;
      this.cargarOutbox();
    });
  }

  get totalFallidosOutbox(): number {
    return this.outboxes.reduce((suma, o) => suma + (o.resumen?.conteo.FALLIDO ?? 0), 0);
  }

  /** Pendientes y fallidos de ambos servicios, del más viejo al más nuevo. */
  get eventosOutbox(): (OutboxEvento & { servicio: ServicioOutbox })[] {
    return this.outboxes
      .flatMap(o => (o.resumen?.pendientesYFallidos ?? []).map(e => ({ ...e, servicio: o.servicio })))
      .sort((a, b) => a.creadoEn.localeCompare(b.creadoEn));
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

  /**
   * Mensajes en la DLQ: el mayor entre el conteo y el largo de la lista (la tabla muestra como
   * máximo 20, y un conteo desfasado nunca debe ocultar mensajes que sí se ven en la tabla).
   */
  get cantidadDlq(): number {
    return Math.max(this.conteoDlq ?? 0, this.mensajesDlq.length);
  }

  /** "Reprocesar todos" y "Purgar" se habilitan si el conteo O la lista indican mensajes. */
  get hayMensajesDlq(): boolean {
    return (this.conteoDlq ?? 0) > 0 || this.mensajesDlq.length > 0;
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
