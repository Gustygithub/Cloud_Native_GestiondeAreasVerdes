import { CommonModule } from '@angular/common';
import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Observable, of, timer } from 'rxjs';
import { catchError, switchMap } from 'rxjs/operators';
import {
  EstadoSimulador, MetricasAreaSnapshot, MetricasResumen, ModoConexion, TipoMensajeInvalido
} from '../../../core/models/metricas.model';
import { mensajeErrorBackend } from '../../../core/services/mensaje-error';
import { MetricasService } from '../../../core/services/metricas.service';
import { IconComponent } from '../../../shared/icon/icon.component';
import { CountUpDirective, ShiftInDirective } from '../../../shared/motion';

/** Puntos que conserva el sparkline de eventos/min. */
export const PUNTOS_SPARKLINE = 60;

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
  imports: [CommonModule, FormsModule, RouterLink, IconComponent, CountUpDirective, ShiftInDirective],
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

  eventosPorSegundo = 10;
  duracionSegundos = 60;
  tipoInvalido: TipoMensajeInvalido = 'json';
  readonly tiposInvalido: { valor: TipoMensajeInvalido; label: string }[] = [
    { valor: 'json', label: 'JSON mal formado' },
    { valor: 'validacion', label: 'Sin campos obligatorios' }
  ];

  /** Copia congelada del historial mientras el gráfico está en pausa (los datos siguen llegando). */
  readonly congelado = signal<number[] | null>(null);
  readonly pausado = computed(() => this.congelado() !== null);
  /** Serie que dibuja el gráfico: la congelada si está en pausa, la viva si no. */
  readonly serie = computed(() => this.congelado() ?? this.historial());

  private ultimaMuestra = 0;
  /** Cuenta las muestras agregadas al final de la serie (dispara el desplazamiento del gráfico). */
  readonly muestras = signal(0);
  /** Lo que avanza el gráfico por muestra, en unidades del viewBox de 600. */
  readonly pasoSparkline = 600 / (PUNTOS_SPARKLINE - 1);

  readonly etiquetaModo = computed(() => ({
    'conectando': 'Conectando…', 'en-vivo': 'En vivo', 'polling': 'Polling (cada 2 s)', 'desconectado': 'Desconectado'
  })[this.modo()]);

  readonly barrasEstado = computed(() => this.barras(this.resumen()?.reportesPorEstado, ETIQUETAS_ESTADO));
  readonly barrasCategoria = computed(() => this.barras(this.resumen()?.reportesPorCategoria, ETIQUETAS_CATEGORIA));

  /** Vista global por área: MetricasGlobalesResponse.areas (snapshots del tópico compactado + parte propia). */
  readonly areas = computed<MetricasAreaSnapshot[]>(() =>
    [...(this.resumen()?.areas ?? [])].sort((a, b) => b.reportesTotales - a.reportesTotales));

  /** eventosDltPorGrupo como lista ordenada (grupo → mensajes rechazados). */
  readonly dltPorGrupo = computed(() =>
    Object.entries(this.resumen()?.eventosDltPorGrupo ?? {})
      .map(([grupo, total]) => ({ grupo, total }))
      .sort((a, b) => b.total - a.total || a.grupo.localeCompare(b.grupo)));

  /** Tope de eventos/s que acepta el backend (EstadoSimuladorResponse.maxEventosPorSegundo). */
  readonly maxEventosPorSegundo = computed(() => this.simulador()?.maxEventosPorSegundo || 500);

  readonly ultimosDlt = computed(() => this.resumen()?.ultimosMensajesDlt ?? []);

  /** Coordenadas del gráfico de área en un viewBox de 600×120. */
  readonly sparkline = computed(() => {
    const datos = this.serie();
    if (datos.length < 2) return { linea: '', area: '', max: Math.max(0, ...datos), x: 600, y: 115 };
    const max = Math.max(1, ...datos);
    const paso = 600 / (PUNTOS_SPARKLINE - 1);
    const x0 = 600 - (datos.length - 1) * paso;
    const y = (v: number) => (115 - (v / max) * 105).toFixed(1);
    const pts = datos.map((v, i) => `${(x0 + i * paso).toFixed(1)},${y(v)}`);
    return { linea: pts.join(' '), area: `${x0.toFixed(1)},120 ${pts.join(' ')} 600,120`, max, x: 600, y: +y(datos[datos.length - 1]) };
  });

  /** Resumen textual de la serie (alternativa accesible al gráfico). */
  readonly resumenSerie = computed(() => {
    const d = this.serie();
    const actual = d[d.length - 1] ?? 0;
    const previo = d.length > 5 ? d[d.length - 6] : d[0] ?? 0;
    const tendencia = actual > previo ? 'al alza' : actual < previo ? 'a la baja' : 'estable';
    const promedio = d.length ? Math.round(d.reduce((a, b) => a + b, 0) / d.length) : 0;
    return { actual, max: d.length ? Math.max(...d) : 0, min: d.length ? Math.min(...d) : 0, promedio, tendencia };
  });

  /** Últimas 10 muestras (más reciente primero) para la tabla alternativa. */
  readonly ultimasMuestras = computed(() =>
    this.serie().slice(-10).reverse().map((valor, i) => ({ etiqueta: i === 0 ? 'Actual' : `hace ~${i} s`, valor })));

  alternarPausa(): void {
    this.congelado.set(this.pausado() ? null : [...this.historial()]);
  }

  ngOnInit(): void {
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

  /** Registra un resumen nuevo (incluye la vista por área) y muestrea eventos/min para el sparkline. */
  aplicar(resumen: MetricasResumen, ahora = Date.now()): void {
    this.resumen.set(resumen);
    const valor = resumen.eventosPorMinuto ?? 0;
    let agregada = false;
    this.historial.update(h => {
      if (h.length > 0 && ahora - this.ultimaMuestra < 900) {
        return [...h.slice(0, -1), valor];
      }
      this.ultimaMuestra = ahora;
      agregada = h.length > 0;
      return [...h, valor].slice(-PUNTOS_SPARKLINE);
    });
    if (agregada) this.muestras.update(n => n + 1);
  }

  iniciarSimulador(): void {
    this.ejecutar(this.metricas.iniciarSimulador(Number(this.eventosPorSegundo), Number(this.duracionSegundos)),
      e => { this.simulador.set(e); return `Simulador iniciado: ${e.eventosPorSegundo} ev/s durante ${e.duracionSegundos} s.`; });
  }

  detenerSimulador(): void {
    this.ejecutar(this.metricas.detenerSimulador(), e => { this.simulador.set(e); return 'Simulador detenido.'; });
  }

  enviarInvalido(): void {
    this.ejecutar(this.metricas.enviarInvalido(this.tipoInvalido),
      r => r.mensaje || `Mensaje inválido (${r.tipo}) publicado en ${r.topico}; el consumidor lo enviará a ` +
        `${r.topicoDltEsperado} sin reintentar.`);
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

  /** Ancho de barra como transform (anima con transición CSS sin provocar layout). */
  escalaBarra(pct: number): string {
    return `scaleX(${Math.max(pct, 1) / 100})`;
  }

  cantidad(mapa: Record<string, number> | undefined, clave: string): number {
    return mapa?.[clave] ?? 0;
  }

  /** Token de color del estado (PENDIENTE → var(--st-pendiente)); siempre acompañado de etiqueta y número. */
  colorEstado(e: string): string {
    return `var(--st-${e.replace(/^EN_/, '').toLowerCase()})`;
  }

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
    return mensajeErrorBackend(err, 'ms-metricas');
  }
}
