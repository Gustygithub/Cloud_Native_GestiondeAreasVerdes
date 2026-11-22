import { CommonModule } from '@angular/common';
import { Component, DestroyRef, ElementRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule, NgForm } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { EMPTY, Observable, Subject, of, timer } from 'rxjs';
import { catchError, filter, finalize, map, startWith, switchMap, tap } from 'rxjs/operators';
import {
  EstadoSimulador, MetricasAreaSnapshot, MetricasResumen, ModoConexion, ResultadoMensajeInvalido, TipoMensajeInvalido
} from '../../../core/models/metricas.model';
import { MetricasService } from '../../../core/services/metricas.service';
import { ConfirmacionService, type IdNotificacion, NotificacionesService, mensajeErrorBackend } from '../../../shared/feedback';
import { IconComponent } from '../../../shared/icon/icon.component';
import { CountUpDirective, ShiftInDirective } from '../../../shared/motion';

/** Puntos que conserva el sparkline de eventos/min. */
export const PUNTOS_SPARKLINE = 60;

/** Cada cuánto se consulta el estado del simulador (ms). */
export const INTERVALO_SONDEO_MS = 3000;
/** Fallos seguidos del sondeo antes de dar el simulador por no disponible (evita parpadeos). */
export const FALLOS_PARA_NO_DISPONIBLE = 2;
/** Tope de duración que acepta el backend (s). */
export const MAX_DURACION_SEGUNDOS = 3600;

export type AccionSimulador = 'iniciar' | 'detener' | 'invalido';

interface Barra { clave: string; label: string; total: number; pct: number; }

const SERVICIO = 'el servicio de métricas';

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
  private readonly notificaciones = inject(NotificacionesService);
  private readonly confirmacion = inject(ConfirmacionService);
  private readonly host: HTMLElement = inject(ElementRef).nativeElement;

  readonly modo = signal<ModoConexion>('conectando');
  readonly resumen = signal<MetricasResumen | null>(null);
  /** eventos/min muestreados como máximo una vez por segundo. */
  readonly historial = signal<number[]>([]);
  readonly simulador = signal<EstadoSimulador | null>(null);
  readonly simuladorDisponible = signal(true);
  /** Motivo de la última falla del sondeo: 404/503 = simulador deshabilitado; otro = servicio caído. */
  readonly causaNoDisponible = signal<'caido' | 'deshabilitado'>('caido');
  /** true mientras se espera el resultado de "Reintentar ahora". */
  readonly reintentando = signal(false);
  /** Acción del simulador en curso (etiqueta "Iniciando…", aria-busy y bloqueo de doble envío). */
  readonly accionEnCurso = signal<AccionSimulador | null>(null);
  readonly procesando = computed(() => this.accionEnCurso() !== null);
  /** Detalle técnico del último mensaje inválido publicado (se muestra en un <details>). */
  readonly ultimoInvalido = signal<ResultadoMensajeInvalido | null>(null);
  readonly maxDuracion = MAX_DURACION_SEGUNDOS;

  private fallosSondeo = 0;
  private avisoCaida = false;
  /** Momento de la última acción local: las respuestas de sondeo pedidas antes se consideran viejas. */
  private marcaAccionLocal = 0;
  private readonly reintentar$ = new Subject<void>();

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
    'conectando': 'Conectando…', 'en-vivo': 'En vivo', 'polling': 'Actualizando cada 2 s', 'desconectado': 'Desconectado'
  })[this.modo()]);

  readonly ayudaModo = computed(() => ({
    'conectando': 'Abriendo la conexión en vivo con el servicio de métricas.',
    'en-vivo': 'Los datos llegan en vivo apenas se procesan.',
    'polling': 'El modo en vivo no está disponible; los datos se consultan cada 2 segundos.',
    'desconectado': 'Sin conexión; se muestran los últimos datos recibidos.'
  })[this.modo()]);

  /** true hasta que llega el primer resumen (KPIs y barras muestran placeholders). */
  readonly cargandoDatos = computed(() => this.resumen() === null);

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
        this.registrarModo(modo);
        if (resumen) this.aplicar(resumen);
      });

    this.reintentar$.pipe(
      startWith(undefined),
      switchMap(() => timer(0, INTERVALO_SONDEO_MS)),
      switchMap(() => {
        const pedido = Date.now();
        return this.metricas.estadoSimulador().pipe(
          map(estado => ({ estado, error: null as unknown, pedido })),
          catchError((error: unknown) => of({ estado: null, error, pedido })));
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(({ estado, error, pedido }) => this.registrarSondeo(estado, error, pedido));
  }

  /** Cambia el modo de conexión y avisa solo al recuperarse de una desconexión. */
  registrarModo(modo: ModoConexion): void {
    if (this.modo() === 'desconectado' && (modo === 'en-vivo' || modo === 'polling')) {
      // El indicador de conexión (role=status) ya lo anuncia: el toast es solo visual.
      this.notificaciones.exito('Conexión restablecida',
        modo === 'polling' ? 'Los datos se actualizan cada 2 s mientras el modo en vivo no está disponible.' : undefined,
        { anunciar: false });
    }
    this.modo.set(modo);
  }

  /** Fuerza una consulta inmediata del simulador y reinicia el intervalo. */
  reintentarAhora(): void {
    this.reintentando.set(true);
    this.reintentar$.next();
  }

  /**
   * Procesa un resultado del sondeo. Solo avisa en las transiciones (caída, recuperación,
   * fin de la simulación), nunca en cada tick.
   */
  registrarSondeo(estado: EstadoSimulador | null, error: unknown = null, pedido = Date.now()): void {
    this.reintentando.set(false);
    if (!estado) {
      const status = (error as { status?: number } | null)?.status;
      this.causaNoDisponible.set(status === 404 || status === 503 ? 'deshabilitado' : 'caido');
      this.fallosSondeo++;
      if (this.fallosSondeo >= FALLOS_PARA_NO_DISPONIBLE && this.simuladorDisponible()) {
        this.simuladorDisponible.set(false);
        if (this.simulador()) {
          this.avisoCaida = true;
          this.notificaciones.advertencia('El simulador no responde', 'Seguimos reintentando cada pocos segundos.');
        }
      }
      return;
    }

    this.fallosSondeo = 0;
    if (!this.simuladorDisponible()) {
      this.simuladorDisponible.set(true);
      if (this.avisoCaida) this.notificaciones.exito('El simulador volvió a estar disponible');
      this.avisoCaida = false;
    }
    // Respuesta pedida antes de una acción local (iniciar/detener): ya no refleja el estado real.
    if (pedido < this.marcaAccionLocal || this.procesando()) return;
    if (this.simulador()?.activo && !estado.activo) {
      this.notificaciones.info('Simulación finalizada', `Se enviaron ${estado.eventosEnviados} eventos.`);
    }
    this.simulador.set(estado);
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

  /** Envía el formulario: valida primero (errores junto a cada campo) y luego inicia la carga. */
  iniciarSimulador(form?: NgForm): void {
    if (this.procesando()) return;
    const eps = Number(this.eventosPorSegundo);
    const dur = Number(this.duracionSegundos);
    const valido = Number.isFinite(eps) && eps >= 1 && eps <= this.maxEventosPorSegundo()
      && Number.isFinite(dur) && dur >= 1 && dur <= MAX_DURACION_SEGUNDOS;
    if (form?.invalid || !valido) {
      form?.control.markAllAsTouched();
      this.enfocarPrimerInvalido();
      return;
    }
    this.ejecutar('iniciar', this.metricas.iniciarSimulador(eps, dur).pipe(
      tap(e => this.simulador.set(e)),
      this.notificaciones.seguir({
        cargando: 'Iniciando simulación…',
        exito: e => `Simulación iniciada: ${e.eventosPorSegundo} eventos/s durante ${e.duracionSegundos} s`,
        error: err => `No se pudo iniciar la simulación. ${mensajeErrorBackend(err, SERVICIO)}`,
        servicio: SERVICIO
      })));
  }

  detenerSimulador(): void {
    if (this.procesando()) return;
    this.confirmacion.confirmar({
      titulo: 'Detener simulación',
      mensaje: 'Se dejarán de publicar eventos de prueba. Puedes iniciar otra cuando quieras.',
      textoConfirmar: 'Detener',
      icono: 'stop'
    }).pipe(filter(Boolean), takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      const id = this.notificaciones.cargando('Deteniendo simulación…');
      this.ejecutar('detener', this.metricas.detenerSimulador().pipe(
        tap({
          next: e => {
            this.simulador.set(e);
            this.notificaciones.exito('Simulación detenida', `Se enviaron ${e.eventosEnviados} eventos.`, { id });
          },
          error: err => this.notificaciones.errorHttp('No se pudo detener la simulación', err, SERVICIO, { id })
        })), id);
    });
  }

  enviarInvalido(): void {
    if (this.procesando()) return;
    const tipo = this.tipoInvalido;
    const etiqueta = this.tiposInvalido.find(t => t.valor === tipo)?.label ?? tipo;
    this.confirmacion.confirmar({
      titulo: 'Enviar mensaje inválido',
      mensaje: 'Se publicará un mensaje de prueba que el sistema rechazará y quedará registrado en la cola de ' +
        'rechazados. No se puede deshacer.',
      textoConfirmar: 'Enviar',
      peligro: true,
      icono: 'alert-octagon'
    }).pipe(filter(Boolean), takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      const id = this.notificaciones.cargando('Enviando mensaje de prueba…');
      this.ejecutar('invalido', this.metricas.enviarInvalido(tipo).pipe(
        tap({
          next: r => {
            this.ultimoInvalido.set(r);
            this.notificaciones.exito('Mensaje de prueba enviado',
              `Aparecerá en "Últimos mensajes rechazados" en unos segundos (${etiqueta}).`, { id });
          },
          error: err => this.notificaciones.errorHttp('No se pudo enviar el mensaje de prueba', err, SERVICIO, { id })
        })), id);
    });
  }

  /** Lleva el scroll y el foco a la tarjeta del simulador (desde el estado vacío de la tabla). */
  irAlSimulador(): void {
    const destino = this.host.querySelector<HTMLElement>('#simulador-titulo');
    if (!destino) return;
    const reducido = typeof matchMedia === 'function' && matchMedia('(prefers-reduced-motion: reduce)').matches;
    destino.scrollIntoView?.({ behavior: reducido ? 'auto' : 'smooth', block: 'start' });
    destino.focus({ preventScroll: true });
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

  /** Corre una acción del simulador: marca la acción en curso y la libera al terminar o al salir de la página. */
  private ejecutar<T>(accion: AccionSimulador, obs: Observable<T>, idCargando?: IdNotificacion): void {
    this.accionEnCurso.set(accion);
    this.marcaAccionLocal = Date.now();
    let resuelto = false;
    obs.pipe(
      tap({ next: () => { resuelto = true; }, error: () => { resuelto = true; } }),
      // El error ya se mostró como toast (seguir/errorHttp): no se propaga.
      catchError(() => EMPTY),
      finalize(() => {
        this.accionEnCurso.set(null);
        this.marcaAccionLocal = Date.now();
        // Si se salió de la página antes de la respuesta, no dejar el toast de "cargando" colgado.
        if (!resuelto && idCargando !== undefined) this.notificaciones.cerrar(idCargando);
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe();
  }

  private enfocarPrimerInvalido(): void {
    // Tras markAllAsTouched la clase ng-invalid ya está; se enfoca en el próximo frame para que el error esté pintado.
    setTimeout(() => this.host.querySelector<HTMLElement>('form.sim input.ng-invalid')?.focus());
  }
}
