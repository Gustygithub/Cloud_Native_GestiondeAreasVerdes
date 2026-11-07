import { HttpClient, HttpDownloadProgressEvent, HttpEventType, HttpHeaders } from '@angular/common/http';
import { Injectable } from '@angular/core';
import { Observable, Subscription, defer, of, throwError, timer } from 'rxjs';
import { catchError, delay, map, switchMap } from 'rxjs/operators';
import { environment } from '../../../environments/environment';
import { DemoKafkaService, ErrorDemo, errorHttpDemo } from '../demo/demo-kafka.service';
import {
  ActualizacionMetricas, EstadoSimulador, MetricasArea, MetricasResumen, ModoConexion, ResultadoMensajeInvalido,
  TipoMensajeInvalido
} from '../models/metricas.model';
import { MensajeSse, SseParser } from './sse-parser';

/** Eventos SSE de ms-metricas que traen un MetricasResumen (MetricasGlobalesResponse) en "data". */
const EVENTOS_RESUMEN = new Set(['metricas', 'snapshot', 'message']);

/** Opciones del stream (sobrescribibles en tests). */
export interface OpcionesStream {
  /** Periodo del polling de respaldo. */
  intervaloPollingMs: number;
  /** Primer reintento del SSE; luego se duplica hasta backoffMaximoMs. */
  backoffInicialMs: number;
  backoffMaximoMs: number;
  /**
   * HttpClient acumula todo el cuerpo en partialText: pasado este tamaño se reabre
   * la conexión para no crecer en memoria indefinidamente.
   */
  maxCaracteresPorConexion: number;
}

const OPCIONES_DEFECTO: OpcionesStream = {
  intervaloPollingMs: 2000,
  backoffInicialMs: 1000,
  backoffMaximoMs: 30000,
  maxCaracteresPorConexion: 2_000_000
};

/**
 * Métricas en tiempo real (ms-metricas, alimentado por Kafka) y control del simulador.
 *
 * El stream GET /api/metricas/stream está protegido con JWT. EventSource no permite
 * enviar el header Authorization y poner el token en la query string lo dejaría en logs
 * y en el historial, así que se lee con HttpClient (observe: 'events' + reportProgress):
 * el MsalInterceptor adjunta el Bearer y, con provideHttpClient(withFetch()), cada trozo
 * recibido llega como HttpDownloadProgressEvent.partialText, que se parsea con SseParser.
 */
@Injectable({ providedIn: 'root' })
export class MetricasService {
  private readonly baseUrl = environment.metricasApiBaseUrl;
  private readonly demo = environment.demo === true;

  constructor(private http: HttpClient, private demoKafka: DemoKafkaService) {}

  /** GET /api/metricas: agregado global (MetricasGlobalesResponse), con la vista global por área en `areas`. */
  obtenerResumen(): Observable<MetricasResumen> {
    if (this.demo) return of(this.demoKafka.resumen()).pipe(delay(120));
    return this.http.get<MetricasResumen>(this.baseUrl);
  }

  /**
   * GET /api/metricas/areas: estado por área de ESTA instancia (MetricasAreaResponse[], con
   * mantenimientosProgramados y eventosProcesados). La vista global por área viene en MetricasResumen.areas.
   */
  obtenerAreas(): Observable<MetricasArea[]> {
    if (this.demo) return of(this.demoKafka.areasMetricas()).pipe(delay(120));
    return this.http.get<MetricasArea[]>(`${this.baseUrl}/areas`);
  }

  /**
   * Stream de métricas. Emite cada resumen recibido junto con el modo de conexión:
   * SSE "en-vivo"; si falla, reintenta con backoff exponencial y mientras tanto hace
   * polling de GET /api/metricas cada 2 s ("polling", o "desconectado" si tampoco
   * responde). Al desuscribirse cierra la conexión y cancela timers.
   */
  stream(opciones: Partial<OpcionesStream> = {}): Observable<ActualizacionMetricas> {
    const op = { ...OPCIONES_DEFECTO, ...opciones };

    if (this.demo) {
      return timer(0, 1000).pipe(map(() => ({ modo: 'en-vivo' as ModoConexion, resumen: this.demoKafka.resumen() })));
    }

    return new Observable<ActualizacionMetricas>(suscriptor => {
      const parser = new SseParser();
      let sse: Subscription | null = null;
      let polling: Subscription | null = null;
      let reintento: ReturnType<typeof setTimeout> | null = null;
      let intentos = 0;
      let cerrado = false;

      const emitir = (modo: ModoConexion, resumen: MetricasResumen | null) => {
        if (!cerrado) suscriptor.next({ modo, resumen });
      };

      const detenerPolling = () => { polling?.unsubscribe(); polling = null; };

      const iniciarPolling = () => {
        if (polling || cerrado) return;
        polling = timer(0, op.intervaloPollingMs).pipe(
          switchMap(() => this.obtenerResumen().pipe(catchError(() => of(null))))
        ).subscribe(resumen => {
          // Si el SSE se recuperó entre medio, el polling ya no informa nada.
          if (!polling) return;
          emitir(resumen ? 'polling' : 'desconectado', resumen);
        });
      };

      const programarReconexion = () => {
        sse?.unsubscribe();
        sse = null;
        if (cerrado || reintento) return;
        const espera = Math.min(op.backoffMaximoMs, op.backoffInicialMs * 2 ** intentos);
        intentos++;
        iniciarPolling();
        reintento = setTimeout(() => { reintento = null; conectar(); }, espera);
      };

      const procesar = (msg: MensajeSse) => {
        if (!EVENTOS_RESUMEN.has(msg.evento)) return;
        let resumen: MetricasResumen;
        try {
          resumen = JSON.parse(msg.datos) as MetricasResumen;
        } catch {
          return; // un mensaje corrupto no corta el stream
        }
        intentos = 0;
        detenerPolling();
        emitir('en-vivo', resumen);
      };

      const conectar = () => {
        if (cerrado) return;
        parser.reiniciar();
        let consumido = 0;
        if (!polling) emitir('conectando', null);
        sse = this.http.get(`${this.baseUrl}/stream`, {
          observe: 'events',
          reportProgress: true,
          responseType: 'text',
          headers: new HttpHeaders({ Accept: 'text/event-stream', 'Cache-Control': 'no-cache' })
        }).subscribe({
          next: evento => {
            if (evento.type === HttpEventType.DownloadProgress) {
              const texto = (evento as HttpDownloadProgressEvent).partialText ?? '';
              const nuevo = texto.slice(consumido);
              consumido = texto.length;
              parser.push(nuevo).forEach(procesar);
              if (consumido > op.maxCaracteresPorConexion) {
                // Reapertura inmediata, sin backoff ni polling.
                sse?.unsubscribe();
                sse = null;
                conectar();
              }
            } else if (evento.type === HttpEventType.Response) {
              // El servidor cerró el stream (timeout del SseEmitter, reinicio...).
              programarReconexion();
            }
          },
          error: () => programarReconexion()
        });
      };

      conectar();

      return () => {
        cerrado = true;
        sse?.unsubscribe();
        detenerPolling();
        if (reintento) clearTimeout(reintento);
      };
    });
  }

  /* ---------------- Simulador de carga (POST a Kafka desde ms-metricas) ---------------- */

  estadoSimulador(): Observable<EstadoSimulador> {
    if (this.demo) return of(this.demoKafka.estadoSimulador()).pipe(delay(120));
    return this.http.get<EstadoSimulador>(`${this.baseUrl}/simulador`);
  }

  iniciarSimulador(eventosPorSegundo: number, duracionSegundos: number): Observable<EstadoSimulador> {
    if (!Number.isFinite(eventosPorSegundo) || eventosPorSegundo <= 0 || !Number.isFinite(duracionSegundos) || duracionSegundos <= 0) {
      return throwError(() => new Error('Los eventos por segundo y la duración deben ser mayores que 0.'));
    }
    if (this.demo) return this.simular(() => this.demoKafka.iniciarSimulador(eventosPorSegundo, duracionSegundos));
    return this.http.post<EstadoSimulador>(`${this.baseUrl}/simulador/iniciar`, null, {
      params: { eventosPorSegundo, duracionSegundos }
    });
  }

  detenerSimulador(): Observable<EstadoSimulador> {
    if (this.demo) return this.simular(() => this.demoKafka.detenerSimulador());
    return this.http.post<EstadoSimulador>(`${this.baseUrl}/simulador/detener`, null);
  }

  /**
   * POST /api/metricas/simulador/invalido?tipo=json|validacion: publica un mensaje que no pasa la
   * deserialización (json) o la validación del contrato (validacion); el consumidor lo manda a la DLT sin reintentar.
   */
  enviarInvalido(tipo: TipoMensajeInvalido = 'json'): Observable<ResultadoMensajeInvalido> {
    if (this.demo) return this.simular(() => this.demoKafka.enviarInvalido(tipo));
    return this.http.post<ResultadoMensajeInvalido>(`${this.baseUrl}/simulador/invalido`, null, { params: { tipo } });
  }

  /** Operación demo con los mismos errores (status + ErrorResponse) que respondería ms-metricas. */
  private simular<T>(fn: () => T): Observable<T> {
    return defer(() => {
      try {
        return of(fn()).pipe(delay(120));
      } catch (e) {
        const status = e instanceof ErrorDemo ? e.status : 500;
        return throwError(() => errorHttpDemo(status, (e as Error).message));
      }
    });
  }
}
