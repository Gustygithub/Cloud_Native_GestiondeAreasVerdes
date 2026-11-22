import { CommonModule, DOCUMENT } from '@angular/common';
import { Component, OnDestroy, OnInit, inject } from '@angular/core';
import { Observable, Subject, forkJoin, fromEvent, merge, of, timer } from 'rxjs';
import { catchError, exhaustMap, filter, finalize, map, switchMap, takeUntil, tap } from 'rxjs/operators';
import { EstadoCola, EstadoMensajeria, MensajeDlq, OutboxEvento, OutboxResumen, ServicioOutbox } from '../../../core/models/mensajeria.model';
import { MensajeriaService } from '../../../core/services/mensajeria.service';
import { IconComponent } from '../../../shared/icon/icon.component';

/** Cada cuánto se refrescan colas, DLQ y Outbox con "Auto-actualizar" activado. */
export const INTERVALO_AUTO_MS = 5000;

type EventoOutboxFila = OutboxEvento & { servicio: ServicioOutbox };

/** Sección "Mensajería" del Panel Admin: estado de colas, DLQ y simulación de fallas. */
@Component({
  selector: 'app-mensajeria-panel',
  standalone: true,
  imports: [CommonModule, IconComponent],
  templateUrl: './mensajeria-panel.component.html',
  styleUrl: './mensajeria-panel.component.scss'
})
export class MensajeriaPanelComponent implements OnInit, OnDestroy {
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

  /** Refresco automático de colas, DLQ y Outbox (activado por defecto). */
  autoActualizar = true;
  /** Carga de colas + DLQ en curso. */
  cargando = false;
  /** Carga del Outbox en curso. */
  cargandoOutbox = false;
  ultimaActualizacionOutbox: Date | null = null;

  /** Acción del usuario en curso (reprocesar, purgar, reintentar). */
  ocupado = false;
  info = '';
  /** Error de una acción del usuario: el auto-refresco no lo borra. */
  error = '';
  /** Error al cargar datos: se limpia en la siguiente carga correcta. */
  errorCarga = '';

  private readonly destruido$ = new Subject<void>();
  private readonly documento = inject(DOCUMENT);

  private readonly etiquetasMotivo: Record<string, string> = {
    rejected: 'Rechazado', expired: 'Expirado (TTL)', maxlen: 'Cola llena'
  };

  constructor(private mensajeriaService: MensajeriaService) {}

  ngOnInit(): void {
    this.actualizar();
    // Auto-actualizar:
    //  - cada 5 s, solo con la pestaña VISIBLE (oculta = sin pedidos);
    //  - al volver a la pestaña, una carga inmediata;
    //  - exhaustMap ignora disparos mientras el refresco anterior sigue en curso, y el filtro evita
    //    encimarse con una carga manual o una acción (reprocesar, purgar…).
    const tick$ = timer(INTERVALO_AUTO_MS, INTERVALO_AUTO_MS).pipe(filter(() => this.pestanaVisible));
    const vuelveVisible$ = fromEvent(this.documento, 'visibilitychange').pipe(filter(() => this.pestanaVisible));
    merge(tick$, vuelveVisible$).pipe(
      filter(() => this.autoActualizar && !this.cargando && !this.cargandoOutbox && !this.ocupado),
      exhaustMap(() => forkJoin([this.colasYDlq$(false), this.outbox$()])),
      takeUntil(this.destruido$)
    ).subscribe();

    this.mensajeriaService.estadoSimulacion().pipe(takeUntil(this.destruido$)).subscribe({
      next: (s) => { this.simulacionDisponible = true; this.simulacionActiva = s.activo; },
      error: () => (this.simulacionDisponible = false)
    });
  }

  ngOnDestroy(): void {
    this.destruido$.next();
    this.destruido$.complete();
  }

  /** Botón "Actualizar" de la cabecera: colas, DLQ y Outbox. */
  actualizar(): void {
    if (!this.cargando) {
      this.colasYDlq$(true).pipe(takeUntil(this.destruido$)).subscribe();
    }
    this.actualizarOutbox();
  }

  /** Botón "Actualizar" de la sección Outbox. */
  actualizarOutbox(): void {
    if (!this.cargandoOutbox) {
      this.outbox$().pipe(takeUntil(this.destruido$)).subscribe();
    }
  }

  /**
   * Primero estado y conteo; recién después la lista. La inspección de la DLQ saca los mensajes
   * de la cola por un momento: si se pidiera en paralelo, el conteo podría leer 0.
   * Nunca termina en error (lo deja en errorCarga), para no cortar el auto-refresco.
   *
   * @param listarSiempre true en la carga manual/inicial. En el auto-refresco (false) la DLQ solo
   *                      se inspecciona si el conteo es mayor que 0: inspeccionar mueve los mensajes
   *                      (basicGet + nack) y no tiene sentido hacerlo cada 5 s sobre una cola vacía.
   */
  private colasYDlq$(listarSiempre: boolean): Observable<void> {
    this.cargando = true;
    return forkJoin({ estado: this.mensajeriaService.estado(), conteo: this.mensajeriaService.contarDlq() }).pipe(
      tap(({ estado, conteo }) => {
        this.estado = estado;
        this.conteoDlq = conteo.mensajes;
      }),
      switchMap(({ conteo }) => listarSiempre || conteo.mensajes > 0
        ? this.mensajeriaService.listarDlq(20)
        : of<MensajeDlq[]>([])),
      tap(dlq => {
        this.mensajesDlq = dlq;
        this.errorCarga = '';
      }),
      map(() => undefined),
      catchError(err => {
        this.errorCarga = this.mensajeError(err);
        return of(undefined);
      }),
      finalize(() => (this.cargando = false))
    );
  }

  /** Outbox de ambos servicios; un servicio que no responde queda con resumen null. */
  private outbox$(): Observable<void> {
    this.cargandoOutbox = true;
    return forkJoin(this.serviciosOutbox.map(servicio =>
      this.mensajeriaService.outbox(servicio).pipe(
        map(resumen => ({ servicio, resumen: resumen as OutboxResumen | null })),
        catchError(() => of({ servicio, resumen: null as OutboxResumen | null }))
      )
    )).pipe(
      tap(outboxes => {
        this.outboxes = outboxes;
        this.ultimaActualizacionOutbox = new Date();
      }),
      map(() => undefined),
      finalize(() => (this.cargandoOutbox = false))
    );
  }

  private get pestanaVisible(): boolean {
    return this.documento.visibilityState !== 'hidden';
  }

  toggleAutoActualizar(): void {
    this.autoActualizar = !this.autoActualizar;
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
      this.actualizarOutbox();
    });
  }

  get totalFallidosOutbox(): number {
    return this.outboxes.reduce((suma, o) => suma + (o.resumen?.conteo.FALLIDO ?? 0), 0);
  }

  /** Pendientes y fallidos de ambos servicios, del más viejo al más nuevo. */
  get eventosOutbox(): EventoOutboxFila[] {
    return this.outboxes
      .flatMap(o => (o.resumen?.pendientesYFallidos ?? []).map(e => ({ ...e, servicio: o.servicio })))
      .sort((a, b) => a.creadoEn.localeCompare(b.creadoEn));
  }

  /** Los 5 ENVIADO más recientes entre ambos servicios, del último enviado hacia atrás. */
  get enviadosRecientes(): EventoOutboxFila[] {
    return this.outboxes
      .flatMap(o => (o.resumen?.ultimosEnviados ?? []).map(e => ({ ...e, servicio: o.servicio })))
      .sort((a, b) => (b.enviadoEn ?? '').localeCompare(a.enviadoEn ?? ''))
      .slice(0, 5);
  }

  /** Filas de la tabla: primero lo que requiere atención, después los últimos enviados. */
  get filasOutbox(): EventoOutboxFila[] {
    return [...this.eventosOutbox, ...this.enviadosRecientes];
  }

  claseEstadoOutbox(e: OutboxEvento): string {
    return e.estado === 'FALLIDO' ? 'badge-fallido-ob' : e.estado === 'ENVIADO' ? 'badge-enviado-ob' : 'badge-pendiente-ob';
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

  /** Resumen para lectores de pantalla: solo cambia con el total de mensajes o las alertas. */
  get resumenColas(): string {
    if (!this.estado) return '';
    const total = this.colasTrabajo.reduce((n, c) => n + (c.mensajes ?? 0), 0);
    const alertas = this.estado.alertas?.length ?? 0;
    return `${total} mensajes en colas; ${alertas === 0 ? 'sin alertas' : alertas + (alertas === 1 ? ' alerta activa' : ' alertas activas')}.`;
  }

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
