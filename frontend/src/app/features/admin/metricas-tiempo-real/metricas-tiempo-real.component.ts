import { CommonModule } from '@angular/common';
import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Observable, Subject, asyncScheduler, of, timer } from 'rxjs';
import { catchError, switchMap, throttleTime } from 'rxjs/operators';
import { EstadoSimulador, MetricasArea, MetricasResumen, ModoConexion } from '../../../core/models/metricas.model';
import { MetricasService } from '../../../core/services/metricas.service';

/** Puntos que conserva el sparkline de eventos/min. */
export const PUNTOS_SPARKLINE = 60;

/** Como máximo una consulta de GET /api/metricas/areas cada este intervalo, aunque el SSE emita más seguido. */
export const INTERVALO_AREAS_MS = 2000;

interface Barra { clave: string; label: string; total: number; pct: number; }

const ETIQUETAS_ESTADO: Record<string, string> = {
  PENDIENTE: 'Pendiente', EN_REVISION: 'En revisión', EN_MANTENIMIENTO: 'En mantenimiento', RESUELTO: 'Resuelto'
};
const ETIQUETAS_CATEGORIA: Record<string, string> = {
  BASURA: 'Basura', PODA: 'Poda', ILUMINACION: 'Iluminación', JUEGOS_DANADOS: 'Juegos dañados', OTRO: 'Otro'
};

/**
 * Panel "Métricas en tiempo real": muestra lo que ms-metricas agrega a partir de los
 * tópicos Kafka de reportes y mantenimientos, y permite generar carga con el simulador.
 */
@Component({
  selector: 'app-metricas-tiempo-real',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink],
  templateUrl: './metricas-tiempo-real.component.html',
  styleUrl: './metricas-tiempo-real.component.scss'
})
export class MetricasTiempoRealComponent implements OnInit {
  private readonly metricas = inject(MetricasService);
  private readonly destroyRef = inject(DestroyRef);

  readonly modo = signal<ModoConexion>('conectando');
  readonly resumen = signal<MetricasResumen | null>(null);
  /** eventos/min muestreados como máximo una vez por segundo. */
  readonly historial = signal<number[]>([]);
  readonly simulador = signal<EstadoSimulador | null>(null);
  readonly simuladorDisponible = signal(true);
  readonly procesando = signal(false);
  readonly mensaje = signal('');
  readonly error = signal('');
  /** Último estado por área (GET /api/metricas/areas): el agregado global no trae la lista. */
  readonly areasMetricas = signal<MetricasArea[]>([]);

  private readonly refrescoAreas = new Subject<void>();

  eventosPorSegundo = 10;
  duracionSegundos = 60;

  private ultimaMuestra = 0;

  readonly etiquetaModo = computed(() => ({
    'conectando': 'Conectando…', 'en-vivo': 'En vivo', 'polling': 'Polling (cada 2 s)', 'desconectado': 'Desconectado'
  })[this.modo()]);

  readonly barrasEstado = computed(() => this.barras(this.resumen()?.reportesPorEstado, ETIQUETAS_ESTADO));
  readonly barrasCategoria = computed(() => this.barras(this.resumen()?.reportesPorCategoria, ETIQUETAS_CATEGORIA));

  readonly areas = computed(() =>
    [...this.areasMetricas()].sort((a, b) => b.reportesTotales - a.reportesTotales));

  readonly ultimosDlt = computed(() => this.resumen()?.ultimosMensajesDlt ?? []);

  /** Coordenadas del sparkline en un viewBox de 600×120. */
  readonly sparkline = computed(() => {
    const datos = this.historial();
    if (datos.length < 2) return { linea: '', area: '', max: Math.max(0, ...datos) };
    const max = Math.max(1, ...datos);
    const paso = 600 / (PUNTOS_SPARKLINE - 1);
    const x0 = 600 - (datos.length - 1) * paso;
    const pts = datos.map((v, i) => `${(x0 + i * paso).toFixed(1)},${(115 - (v / max) * 105).toFixed(1)}`);
    return { linea: pts.join(' '), area: `${x0.toFixed(1)},120 ${pts.join(' ')} 600,120`, max };
  });

  ngOnInit(): void {
    // Cada resumen nuevo implica que alguna área cambió: se relee el detalle por área (con throttle).
    this.refrescoAreas.pipe(
      throttleTime(INTERVALO_AREAS_MS, asyncScheduler, { leading: true, trailing: true }),
      switchMap(() => this.metricas.obtenerAreas().pipe(catchError(() => of(null)))),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(areas => { if (areas) this.areasMetricas.set(areas); });

    this.metricas.stream()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(({ modo, resumen }) => {
        this.modo.set(modo);
        if (resumen) this.aplicar(resumen);
      });

    timer(0, 3000).pipe(
      switchMap(() => this.metricas.estadoSimulador().pipe(catchError(() => of(null)))),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(estado => {
      this.simuladorDisponible.set(estado !== null);
      if (estado) this.simulador.set(estado);
    });
  }

  /** Registra un resumen nuevo, muestrea eventos/min para el sparkline y pide refrescar las áreas. */
  aplicar(resumen: MetricasResumen, ahora = Date.now()): void {
    this.resumen.set(resumen);
    this.refrescoAreas.next();
    const valor = resumen.eventosUltimoMinuto ?? 0;
    this.historial.update(h => {
      if (h.length > 0 && ahora - this.ultimaMuestra < 900) {
        return [...h.slice(0, -1), valor];
      }
      this.ultimaMuestra = ahora;
      return [...h, valor].slice(-PUNTOS_SPARKLINE);
    });
  }

  iniciarSimulador(): void {
    this.ejecutar(this.metricas.iniciarSimulador(Number(this.eventosPorSegundo), Number(this.duracionSegundos)),
      e => { this.simulador.set(e); return `Simulador iniciado: ${e.eventosPorSegundo} ev/s durante ${e.duracionSegundos} s.`; });
  }

  detenerSimulador(): void {
    this.ejecutar(this.metricas.detenerSimulador(), e => { this.simulador.set(e); return 'Simulador detenido.'; });
  }

  enviarInvalido(): void {
    this.ejecutar(this.metricas.enviarInvalido(),
      r => `Mensaje inválido (${r.tipo}) publicado en ${r.topico}; el consumidor lo enviará a ` +
        `${r.topicoDltEsperado ?? r.topico + '.DLT'} sin reintentar.`);
  }

  formatoDuracion(segundos: number | null | undefined): string {
    if (segundos === null || segundos === undefined || !Number.isFinite(segundos)) return '—';
    const s = Math.round(segundos);
    if (s < 60) return `${s} s`;
    const min = Math.floor(s / 60);
    if (min < 60) return `${min} min`;
    const h = Math.floor(min / 60);
    if (h < 48) return `${h} h ${min % 60} min`;
    return `${Math.floor(h / 24)} d ${h % 24} h`;
  }

  cantidad(mapa: Record<string, number> | undefined, clave: string): number {
    return mapa?.[clave] ?? 0;
  }

  claseBadge(e: string): string { return 'badge-' + e.toLowerCase(); }

  private barras(mapa: Record<string, number> | undefined, etiquetas: Record<string, string>): Barra[] {
    const claves = Object.keys(etiquetas);
    const total = claves.reduce((s, k) => s + (mapa?.[k] ?? 0), 0) || 1;
    return claves.map(clave => {
      const t = mapa?.[clave] ?? 0;
      return { clave, label: etiquetas[clave], total: t, pct: Math.round((t / total) * 100) };
    });
  }

  private ejecutar<T>(obs: Observable<T>, exito: (r: T) => string): void {
    this.procesando.set(true);
    this.error.set('');
    this.mensaje.set('');
    obs.subscribe({
      next: r => { this.mensaje.set(exito(r)); this.procesando.set(false); },
      error: err => { this.error.set(this.mensajeError(err)); this.procesando.set(false); }
    });
  }

  private mensajeError(err: unknown): string {
    const e = err as { status?: number; message?: string; error?: { message?: string } };
    if (e.status === 403) return 'No tenés permiso para esta acción (403).';
    if (e.status === 409) return e.error?.message ?? 'El simulador ya está en ejecución (409).';
    if (e.status === 0) return 'No hay conexión con ms-metricas.';
    return e.error?.message ?? e.message ?? 'Ocurrió un error al comunicarse con ms-metricas.';
  }
}
