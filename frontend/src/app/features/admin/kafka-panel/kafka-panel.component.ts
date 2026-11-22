import { CommonModule } from '@angular/common';
import {
  Component, DestroyRef, ElementRef, Injector, OnInit, afterNextRender, inject, signal
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Observable, of, timer } from 'rxjs';
import { catchError, filter, finalize } from 'rxjs/operators';
import {
  ClusterInfo, ConfigTopico, ConsumerGroupDetalle, ConsumerGroupResumen, EstrategiaReset, OffsetParticionGrupo,
  ParticionInfo, TopicoDetalle, TopicoResumen, VerificacionPlataforma
} from '../../../core/models/kafka.model';
import { KafkaAdminService } from '../../../core/services/kafka-admin.service';
import { IconComponent } from '../../../shared/icon/icon.component';
import { ConfirmacionService, NotificacionesService, mensajeErrorBackend } from '../../../shared/feedback';

const INTERVALO_AUTO_MS = 5000;
const SERVICIO = 'ms-kafka-admin';
/** Fallos seguidos del refresco automático antes de pausarlo. */
const MAX_FALLOS_REFRESCO = 3;
/** Un toast con id fijo por fuente del refresco automático: no se apilan y cada uno se cierra al recuperarse. */
const ID_TOAST_REFRESCO = 'kafka-refresco';
type FuenteRefresco = 'grupos' | 'topico' | 'grupo';
const ID_TOAST_FUENTE: Record<FuenteRefresco, string> = {
  grupos: ID_TOAST_REFRESCO,
  topico: 'kafka-refresco-topico',
  grupo: 'kafka-refresco-grupo'
};
const PATRON_NOMBRE = /^[a-zA-Z0-9._-]{1,249}$/;

/** Políticas de limpieza aceptadas por Kafka para cleanup.policy. */
export const POLITICAS_LIMPIEZA = ['delete', 'compact', 'compact,delete'];

/** Operación en curso: solo el botón que la lanzó muestra el progreso; el resto queda deshabilitado. */
export type AccionKafka = 'crear' | 'configs' | 'particiones' | 'eliminarTopico' | 'reset' | 'eliminarGrupo';

/** Formularios cuyos errores se muestran tras el primer envío. */
type FormularioKafka = 'crear' | 'configs' | 'reset';

/**
 * Panel de administración de Kafka (ms-kafka-admin): clúster, tópicos y consumer groups.
 * Las operaciones irreversibles (aumentar particiones, eliminar tópico/grupo, reset de offsets)
 * piden confirmación con ConfirmacionService; el resultado se informa con toasts (NotificacionesService).
 */
@Component({
  selector: 'app-kafka-panel',
  standalone: true,
  imports: [CommonModule, FormsModule, RouterLink, IconComponent],
  templateUrl: './kafka-panel.component.html',
  styleUrl: './kafka-panel.component.scss'
})
export class KafkaPanelComponent implements OnInit {
  private readonly kafka = inject(KafkaAdminService);
  private readonly notificaciones = inject(NotificacionesService);
  private readonly confirmacion = inject(ConfirmacionService);
  private readonly destroyRef = inject(DestroyRef);
  private readonly injector = inject(Injector);
  private readonly host: ElementRef<HTMLElement> = inject(ElementRef);

  readonly politicas = POLITICAS_LIMPIEZA;
  readonly estrategias: { valor: EstrategiaReset; label: string }[] = [
    { valor: 'EARLIEST', label: 'Desde el inicio' },
    { valor: 'LATEST', label: 'Desde el final' },
    { valor: 'OFFSET', label: 'Offset exacto' },
    { valor: 'TIMESTAMP', label: 'Desde una fecha y hora' }
  ];

  cluster: ClusterInfo | null = null;
  topicos: TopicoResumen[] = [];
  grupos: ConsumerGroupResumen[] = [];
  mostrarInternos = false;

  topico: TopicoDetalle | null = null;
  grupo: ConsumerGroupDetalle | null = null;

  /* Edición del tópico seleccionado */
  retentionMs = '';
  cleanupPolicy = 'delete';
  nuevasParticiones: number | null = null;

  /* Crear tópico */
  nuevoNombre = '';
  nuevoParticiones = 3;
  nuevoRf = 3;
  nuevoRetention = '';
  nuevoCleanup = 'delete';

  /* Reset de offsets */
  resetTopico = '';
  resetEstrategia: EstrategiaReset = 'EARLIEST';
  resetValor: number | null = null;
  resetFecha = '';
  /** ResetOffsetsRequest.crearSiNoExiste: sin esto, un groupId desconocido responde 404. */
  resetCrearGrupo = false;

  /* Verificación del contrato (GET /topics/plataforma/verificacion) */
  verificacion: VerificacionPlataforma | null = null;
  verificando = false;
  errorVerificacion = '';

  autoActualizar = true;
  cargando = false;
  errorCluster = '';
  /** Errores de la carga manual/inicial (banner superior con "Reintentar"). */
  errorTopicos = '';
  errorGrupos = '';

  /** Operación de escritura en curso (null = ninguna). */
  readonly accionEnCurso = signal<AccionKafka | null>(null);
  /** Detalle que se está abriendo: 'topico:<nombre>' o 'grupo:<groupId>'. */
  readonly cargandoDetalle = signal<string | null>(null);

  /** Campos que perdieron el foco y formularios ya enviados: solo entonces se muestran sus errores. */
  private readonly tocados = new Set<string>();
  private readonly enviados = new Set<FormularioKafka>();
  /** Fallos seguidos del refresco automático por fuente (lista de grupos, detalle de tópico, detalle de grupo). */
  private readonly fallosRefresco: Record<FuenteRefresco, number> = { grupos: 0, topico: 0, grupo: 0 };

  get procesando(): boolean {
    return this.accionEnCurso() !== null;
  }

  get errorCarga(): string {
    return [...new Set([this.errorTopicos, this.errorGrupos].filter(Boolean))].join(' ');
  }

  get topicosVisibles(): TopicoResumen[] {
    return this.mostrarInternos ? this.topicos : this.topicos.filter(t => !t.interno && !t.nombre.startsWith('__'));
  }

  /** Hay tópicos, pero todos son internos y el filtro los oculta. */
  get hayInternosOcultos(): boolean {
    return !this.mostrarInternos && this.topicos.length > 0;
  }

  get topicosDelGrupo(): string[] {
    return [...new Set((this.grupo?.offsets ?? []).map(o => o.topico))];
  }

  get grupoActivo(): boolean {
    return (this.grupo?.miembros.length ?? 0) > 0;
  }

  /** id del broker controlador (ClusterResponse.controller). */
  get controladorId(): number | null {
    return this.cluster?.controller?.id ?? null;
  }

  /**
   * clientId del miembro que tiene asignada cada partición del grupo, derivado de
   * miembros[].asignaciones (el backend no lo incluye en OffsetParticionResponse).
   */
  get consumidorPorParticion(): Map<string, string> {
    const mapa = new Map<string, string>();
    for (const m of this.grupo?.miembros ?? []) {
      for (const a of m.asignaciones) mapa.set(`${a.topico}-${a.particion}`, m.clientId);
    }
    return mapa;
  }

  consumidorDe(o: OffsetParticionGrupo): string | null {
    return this.consumidorPorParticion.get(`${o.topico}-${o.particion}`) ?? null;
  }

  asignacionesTexto(asignaciones: { topico: string; particion: number }[]): string {
    return asignaciones.map(a => `${a.topico}-${a.particion}`).join(', ') || '—';
  }

  /** Valor de una config del tópico por nombre (configs llega como lista de ConfigResponse). */
  valorConfig(nombre: string): string | null {
    return this.topico?.configs.find(c => c.nombre === nombre)?.valor ?? null;
  }

  ngOnInit(): void {
    this.actualizar();
    timer(INTERVALO_AUTO_MS, INTERVALO_AUTO_MS).pipe(
      filter(() => this.autoActualizar && !this.procesando && (typeof document === 'undefined' || !document.hidden)),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe(() => this.refrescarDinamico());
  }

  actualizar(): void {
    this.cargando = true;
    this.kafka.cluster().pipe(catchError(err => { this.errorCluster = this.mensajeError(err); return of(null); }))
      .subscribe(c => { if (c) { this.cluster = c; this.errorCluster = ''; } });
    this.cargarTopicos();
    this.cargarGrupos(() => (this.cargando = false));
    this.verificarContrato();
  }

  /** Compara los tópicos de la plataforma con el contrato (existencia, particiones, RF, configs, DLT). */
  verificarContrato(): void {
    this.verificando = true;
    this.kafka.verificarPlataforma().subscribe({
      next: v => { this.verificacion = v; this.errorVerificacion = ''; this.verificando = false; },
      error: err => { this.errorVerificacion = this.mensajeError(err); this.verificando = false; }
    });
  }

  get lagTotalGrupos(): number {
    return this.grupos.reduce((t, g) => t + g.lagTotal, 0);
  }

  get topicosFueraDeContrato(): number {
    return this.verificacion?.topicos.filter(t => !t.cumple).length ?? 0;
  }

  /** Lo que cambia solo con el tráfico: offsets y lag. Los fallos se avisan con un único toast. */
  private refrescarDinamico(): void {
    this.cargarGrupos(undefined, true);
    if (this.grupo) this.cargarGrupo(this.grupo.groupId, false);
    if (this.topico) this.cargarTopico(this.topico.nombre, false);
  }

  cargarTopicos(): void {
    this.kafka.listarTopicos().subscribe({
      next: t => { this.topicos = t; this.errorTopicos = ''; },
      error: err => (this.errorTopicos = this.mensajeError(err))
    });
  }

  cargarGrupos(fin?: () => void, automatico = false): void {
    this.kafka.listarGrupos().subscribe({
      next: g => {
        this.grupos = g;
        this.errorGrupos = '';
        this.recuperado('grupos');
        fin?.();
      },
      error: err => {
        if (automatico) this.falloRefresco('grupos', 'No se pudieron actualizar los consumer groups', err);
        else this.errorGrupos = this.mensajeError(err);
        fin?.();
      }
    });
  }

  /**
   * Fallo del refresco automático: toast con id fijo por fuente (no se apila) y botón "Reintentar".
   * Solo se anuncia al lector de pantalla el primer fallo de la racha y la pausa; tras
   * MAX_FALLOS_REFRESCO fallos seguidos de una misma fuente se pausa el refresco.
   */
  private falloRefresco(fuente: FuenteRefresco, titulo: string, err: unknown): void {
    const fallos = ++this.fallosRefresco[fuente];
    const pausar = fallos >= MAX_FALLOS_REFRESCO && this.autoActualizar;
    if (pausar) this.autoActualizar = false;
    this.notificaciones.error(
      titulo,
      this.mensajeError(err) + (pausar ? ' Se pausó la auto-actualización.' : ''),
      {
        id: ID_TOAST_FUENTE[fuente],
        anunciar: fallos === 1 || pausar,
        accion: { etiqueta: 'Reintentar', alHacer: () => this.reintentarRefresco() }
      }
    );
  }

  /** "Reintentar" del toast: recarga todo y también los detalles abiertos. */
  private reintentarRefresco(): void {
    this.actualizar();
    if (this.grupo) this.cargarGrupo(this.grupo.groupId, false);
    if (this.topico) this.cargarTopico(this.topico.nombre, false);
  }

  /** Primera respuesta correcta tras una racha de fallos: se cierra su toast y se reinicia el contador. */
  private recuperado(fuente: FuenteRefresco): void {
    if (this.fallosRefresco[fuente] > 0) this.notificaciones.cerrar(ID_TOAST_FUENTE[fuente]);
    this.fallosRefresco[fuente] = 0;
  }

  /* ================= Validación junto al campo ================= */

  tocar(campo: string): void { this.tocados.add(campo); }

  /** El error de un campo se muestra tras perder el foco o tras el primer envío de su formulario. */
  ver(campo: string, form: FormularioKafka): boolean {
    return this.tocados.has(campo) || this.enviados.has(form);
  }

  get errorNombre(): string {
    const nombre = this.nuevoNombre.trim();
    if (!nombre) return 'Escribe un nombre para el tópico.';
    return PATRON_NOMBRE.test(nombre) ? '' : 'Solo letras, números, punto, guion y guion bajo (máx. 249).';
  }

  get errorNuevoParticiones(): string { return this.errorEnteroPositivo(this.nuevoParticiones); }

  get errorNuevoRf(): string { return this.errorEnteroPositivo(this.nuevoRf); }

  get errorNuevoRetention(): string { return this.errorRetencion(this.nuevoRetention); }

  get errorRetention(): string { return this.errorRetencion(this.retentionMs); }

  get errorOffset(): string {
    if (this.resetEstrategia !== 'OFFSET') return '';
    const v = this.resetValor;
    return v === null || String(v) === '' || Number(v) < 0 || !Number.isFinite(Number(v))
      ? 'Indica un offset mayor o igual a 0.' : '';
  }

  get errorFecha(): string {
    if (this.resetEstrategia !== 'TIMESTAMP') return '';
    return Number.isNaN(Date.parse(this.resetFecha)) ? 'Indica una fecha y hora válidas.' : '';
  }

  /**
   * Errores visibles del formulario de creación (deshabilitan "Crear tópico"). Solo cuentan los
   * que ya se ven junto al campo: un error aún oculto lo revela validarAlEnviar al pulsar el botón.
   */
  get crearConErrores(): boolean {
    return (this.ver('nombre', 'crear') && !!this.errorNombre) ||
      (this.ver('part', 'crear') && !!this.errorNuevoParticiones) ||
      (this.ver('rf', 'crear') && !!this.errorNuevoRf) ||
      (this.ver('ret', 'crear') && !!this.errorNuevoRetention);
  }

  /** id del primer error visible del formulario de creación (para aria-describedby del botón). */
  get idErrorCrear(): string | null {
    if (this.ver('nombre', 'crear') && this.errorNombre) return 'kafka-err-nombre';
    if (this.ver('part', 'crear') && this.errorNuevoParticiones) return 'kafka-err-part';
    if (this.ver('rf', 'crear') && this.errorNuevoRf) return 'kafka-err-rf';
    if (this.ver('ret', 'crear') && this.errorNuevoRetention) return 'kafka-err-ret';
    return null;
  }

  get resetConErrores(): boolean {
    return (this.ver('rv', 'reset') && !!this.errorOffset) || (this.ver('rfecha', 'reset') && !!this.errorFecha);
  }

  private errorEnteroPositivo(v: number | null): string {
    return v === null || !Number.isInteger(Number(v)) || Number(v) < 1 || String(v) === ''
      ? 'Debe ser un número entero mayor o igual a 1.' : '';
  }

  private errorRetencion(valor: string): string {
    const v = String(valor ?? '').trim();
    if (!v) return '';
    return /^-?\d+$/.test(v) && Number(v) >= -1 ? '' : 'Usa un número entero de milisegundos, o -1 para sin límite.';
  }

  /** Marca el formulario como enviado y lleva el foco al primer campo con error. */
  private validarAlEnviar(form: FormularioKafka, campos: [id: string, error: string][]): boolean {
    this.enviados.add(form);
    const primero = campos.find(([, error]) => !!error);
    if (!primero) return true;
    afterNextRender(() => this.host.nativeElement.querySelector<HTMLElement>(`#${primero[0]}`)?.focus(),
      { injector: this.injector });
    return false;
  }

  /* ================= Tópicos ================= */

  seleccionarTopico(nombre: string): void {
    this.cargarTopico(nombre, true, true);
  }

  private cargarTopico(nombre: string, reiniciarFormulario: boolean, enfocar = false): void {
    if (enfocar) this.cargandoDetalle.set('topico:' + nombre);
    this.kafka.detalleTopico(nombre).pipe(
      finalize(() => { if (enfocar) this.cargandoDetalle.set(null); })
    ).subscribe({
      next: d => {
        this.topico = d;
        this.recuperado('topico');
        if (reiniciarFormulario) {
          this.retentionMs = this.valorConfig('retention.ms') ?? '';
          this.cleanupPolicy = this.valorConfig('cleanup.policy') ?? 'delete';
          this.nuevasParticiones = d.particiones + 1;
          this.tocados.delete('retention');
          this.enviados.delete('configs');
        }
        if (enfocar) this.enfocar('#kafka-detalle-topico');
      },
      error: err => {
        if (!reiniciarFormulario && (err as { status?: number }).status === 404) {
          const teniaFoco = this.focoDentro('.detalle-topico');
          this.topico = null;
          this.notificaciones.info(`El tópico ${nombre} ya no existe`, 'Se cerró su detalle; puede haberlo eliminado otra persona.');
          if (teniaFoco) this.enfocar('#kafka-h-topicos');
        } else if (reiniciarFormulario) {
          this.notificaciones.errorHttp(`No se pudo abrir el tópico ${nombre}`, err, SERVICIO);
        } else {
          this.falloRefresco('topico', `No se pudo actualizar el tópico ${nombre}`, err);
        }
      }
    });
  }

  cerrarTopico(): void {
    const nombre = this.topico?.nombre;
    this.topico = null;
    if (nombre) this.enfocarBotonVer('topico', nombre);
  }

  configsOrdenadas(configs: ConfigTopico[]): ConfigTopico[] {
    return [...configs].sort((a, b) => a.nombre.localeCompare(b.nombre));
  }

  mensajesParticion(p: ParticionInfo): number { return p.mensajes ?? Math.max(0, p.offsetFin - p.offsetInicio); }

  isrIncompleto(p: ParticionInfo): boolean { return p.lider === null || p.isr.length < p.replicas.length; }

  /**
   * Solo las claves que cambiaron: en los tópicos protegidos el backend rechaza (409)
   * cualquier cambio de cleanup.policy, aunque sea al mismo valor.
   */
  private cambiosConfig(): Record<string, string> {
    const configs: Record<string, string> = {};
    if (!this.topico) return configs;
    if (!this.topico.protegido && this.cleanupPolicy !== (this.valorConfig('cleanup.policy') ?? 'delete')) {
      configs['cleanup.policy'] = this.cleanupPolicy;
    }
    const retention = String(this.retentionMs ?? '').trim();
    if (retention && !this.errorRetention && retention !== this.valorConfig('retention.ms')) {
      configs['retention.ms'] = retention;
    }
    return configs;
  }

  get hayCambiosConfig(): boolean {
    return Object.keys(this.cambiosConfig()).length > 0;
  }

  guardarConfigs(): void {
    if (!this.topico || this.procesando) return;
    if (!this.validarAlEnviar('configs', [['kafka-in-retention', this.errorRetention]])) return;
    const configs = this.cambiosConfig();
    if (Object.keys(configs).length === 0) {
      this.notificaciones.info('No hay cambios que guardar', 'Modifica la retención o la política de limpieza.');
      return;
    }
    const nombre = this.topico.nombre;
    const protegido = this.topico.protegido;
    this.ejecutar('configs', this.kafka.actualizarConfigs(nombre, configs), {
      cargando: 'Guardando configuración…', error: `No se pudo guardar la configuración de ${nombre}`
    }, r => {
      // La respuesta (ConfigsActualizadasResponse) no trae el detalle: se vuelve a leer.
      this.cargarTopico(nombre, true);
      if (protegido) this.verificarContrato();
      const aplicadas = Object.keys(r.aplicadas ?? {});
      const restablecidas = r.restablecidas ?? [];
      return {
        titulo: 'Configuración guardada',
        detalle: `${r.topico}: ${aplicadas.join(', ') || 'sin cambios'}` +
          (restablecidas.length ? ` · restablecidas: ${restablecidas.join(', ')}` : '')
      };
    });
  }

  aumentarParticiones(): void {
    if (!this.topico || this.procesando) return;
    if (this.topico.protegido) {
      this.notificaciones.advertencia('No se pueden cambiar las particiones',
        `${this.topico.nombre} es parte de la plataforma de streaming: sus particiones las fija el contrato de tópicos.`);
      return;
    }
    const actual = this.topico.particiones;
    const nuevas = Number(this.nuevasParticiones);
    if (!this.nuevasParticiones || !Number.isInteger(nuevas) || nuevas <= actual) {
      this.notificaciones.advertencia('Indica cuántas particiones quieres', `Debe ser mayor que ${actual}.`);
      return;
    }
    const nombre = this.topico.nombre;
    this.confirmacion.confirmar({
      titulo: 'Aumentar particiones',
      mensaje: `«${nombre}» pasará de ${actual} a ${nuevas} particiones. No se puede revertir y las claves nuevas ` +
        'pueden ir a otra partición (el orden por área se mantiene solo hacia adelante).',
      textoConfirmar: `Aumentar a ${nuevas} particiones`,
      peligro: true,
      icono: 'alert'
    }).pipe(filter(Boolean), takeUntilDestroyed(this.destroyRef)).subscribe(() =>
      this.ejecutar('particiones', this.kafka.aumentarParticiones(nombre, nuevas), {
        cargando: 'Aumentando particiones…', error: `No se pudieron aumentar las particiones de ${nombre}`
      }, r => {
        this.cargarTopico(nombre, true);
        this.cargarTopicos();
        return {
          titulo: 'Particiones aumentadas',
          detalle: `${r.nombre} pasó de ${r.particionesAnteriores} a ${r.particionesActuales} particiones` +
            (r.dltAmpliada ? `; también se amplió su DLT ${r.dltAmpliada} al mismo total.` : '.')
        };
      }));
  }

  eliminarTopico(): void {
    if (!this.topico || this.procesando) return;
    const nombre = this.topico.nombre;
    if (this.topico.protegido) {
      this.notificaciones.advertencia('No se puede eliminar el tópico',
        `${nombre} es parte de la plataforma de streaming: ms-kafka-admin no permite eliminarlo.`);
      return;
    }
    this.confirmacion.confirmar({
      titulo: 'Eliminar tópico',
      mensaje: `Se borrarán todos los mensajes de «${nombre}». No se puede deshacer.`,
      textoConfirmar: 'Eliminar tópico',
      iconoConfirmar: 'trash',
      peligro: true
    }).pipe(filter(Boolean), takeUntilDestroyed(this.destroyRef)).subscribe(() =>
      this.ejecutar('eliminarTopico', this.kafka.eliminarTopico(nombre), {
        cargando: 'Eliminando tópico…', error: `No se pudo eliminar el tópico ${nombre}`
      }, () => {
        this.topico = null;
        this.cargarTopicos();
        this.enfocar('#kafka-h-topicos');
        return { titulo: 'Tópico eliminado', detalle: nombre };
      }));
  }

  crearTopico(): void {
    if (this.procesando) return;
    const valido = this.validarAlEnviar('crear', [
      ['kafka-in-nombre', this.errorNombre],
      ['kafka-in-part', this.errorNuevoParticiones],
      ['kafka-in-rf', this.errorNuevoRf],
      ['kafka-in-ret', this.errorNuevoRetention]
    ]);
    if (!valido) return;
    const nombre = this.nuevoNombre.trim();
    const configs: Record<string, string> = { 'cleanup.policy': this.nuevoCleanup };
    if (String(this.nuevoRetention).trim()) configs['retention.ms'] = String(this.nuevoRetention).trim();
    this.ejecutar('crear', this.kafka.crearTopico({
      nombre, particiones: Number(this.nuevoParticiones), factorReplicacion: Number(this.nuevoRf), configs
    }), { cargando: 'Creando tópico…', error: `No se pudo crear el tópico ${nombre}` }, () => {
      this.nuevoNombre = '';
      this.nuevoRetention = '';
      ['nombre', 'part', 'rf', 'ret'].forEach(c => this.tocados.delete(c));
      this.enviados.delete('crear');
      this.cargarTopicos();
      this.seleccionarTopico(nombre);
      return { titulo: 'Tópico creado', detalle: nombre };
    });
  }

  /* ================= Consumer groups ================= */

  seleccionarGrupo(groupId: string): void {
    this.cargarGrupo(groupId, true, true);
  }

  private cargarGrupo(groupId: string, reiniciarFormulario: boolean, enfocar = false): void {
    if (enfocar) this.cargandoDetalle.set('grupo:' + groupId);
    this.kafka.detalleGrupo(groupId).pipe(
      finalize(() => { if (enfocar) this.cargandoDetalle.set(null); })
    ).subscribe({
      next: g => {
        this.grupo = g;
        this.recuperado('grupo');
        if (reiniciarFormulario || !this.topicosDelGrupo.includes(this.resetTopico)) {
          this.resetTopico = this.topicosDelGrupo[0] ?? '';
        }
        if (reiniciarFormulario) {
          this.tocados.delete('rv');
          this.tocados.delete('rfecha');
          this.enviados.delete('reset');
        }
        if (enfocar) this.enfocar('#kafka-detalle-grupo');
      },
      error: err => {
        if (!reiniciarFormulario && (err as { status?: number }).status === 404) {
          const teniaFoco = this.focoDentro('.detalle-grupo');
          this.grupo = null;
          this.notificaciones.info(`El consumer group ${groupId} ya no existe`,
            'Se cerró su detalle; puede haberlo eliminado otra persona.');
          if (teniaFoco) this.enfocar('#kafka-h-grupos');
        } else if (reiniciarFormulario) {
          this.notificaciones.errorHttp(`No se pudo abrir el consumer group ${groupId}`, err, SERVICIO);
        } else {
          this.falloRefresco('grupo', `No se pudo actualizar el consumer group ${groupId}`, err);
        }
      }
    });
  }

  cerrarGrupo(): void {
    const groupId = this.grupo?.groupId;
    this.grupo = null;
    if (groupId) this.enfocarBotonVer('grupo', groupId);
  }

  /** Consecuencia en lenguaje humano de cada estrategia de reset. */
  private consecuenciaReset(valor: string | null): string {
    switch (this.resetEstrategia) {
      case 'EARLIEST': return 'Desde el inicio: los mensajes ya procesados se volverán a procesar.';
      case 'LATEST': return 'Desde el final: los mensajes pendientes se omitirán sin procesarse.';
      case 'OFFSET': return `Al offset ${valor}: según la posición actual, se volverán a procesar u omitirán mensajes.`;
      default: return `Desde ${new Date(Number(valor)).toLocaleString('es-CL')}: ` +
        'se volverán a procesar u omitirán los mensajes posteriores a esa fecha.';
    }
  }

  resetearOffsets(): void {
    if (!this.grupo || !this.resetTopico || this.procesando) return;
    if (this.grupoActivo) {
      this.notificaciones.advertencia('El grupo tiene consumidores conectados', 'Detenlos para poder resetear offsets.');
      return;
    }
    const valido = this.validarAlEnviar('reset', [['kafka-in-rv', this.errorOffset], ['kafka-in-rfecha', this.errorFecha]]);
    if (!valido) return;
    // ResetOffsetsRequest.valor es String en el backend: offset absoluto o epoch millis.
    let valor: string | null = null;
    if (this.resetEstrategia === 'OFFSET') valor = String(Math.trunc(Number(this.resetValor)));
    else if (this.resetEstrategia === 'TIMESTAMP') valor = String(Date.parse(this.resetFecha));
    const { groupId } = this.grupo;
    const topico = this.resetTopico;
    const solicitud = { topico, estrategia: this.resetEstrategia, valor, crearSiNoExiste: this.resetCrearGrupo };
    this.confirmacion.confirmar({
      titulo: 'Resetear offsets',
      mensaje: `Grupo «${groupId}» en «${topico}». ${this.consecuenciaReset(valor)}`,
      textoConfirmar: 'Resetear offsets',
      peligro: true,
      icono: 'refresh'
    }).pipe(filter(Boolean), takeUntilDestroyed(this.destroyRef)).subscribe(() =>
      this.ejecutar('reset', this.kafka.resetOffsets(groupId, solicitud), {
        cargando: 'Reseteando offsets…', error: 'No se pudieron resetear los offsets'
      }, r => {
        this.cargarGrupo(groupId, false);
        this.cargarGrupos();
        const n = r.particiones?.length ?? 0;
        return { titulo: 'Offsets reiniciados', detalle: `${groupId} en ${topico}: ${n} ${n === 1 ? 'partición' : 'particiones'}.` };
      }));
  }

  eliminarGrupo(): void {
    if (!this.grupo || this.procesando) return;
    const { groupId } = this.grupo;
    if (this.grupoActivo) {
      this.notificaciones.advertencia('El grupo tiene consumidores conectados', 'Detenlos para poder eliminar el grupo.');
      return;
    }
    this.confirmacion.confirmar({
      titulo: 'Eliminar consumer group',
      mensaje: `Se perderán los offsets confirmados de «${groupId}»: al volver a conectarse leerá según su política inicial. No se puede deshacer.`,
      textoConfirmar: 'Eliminar grupo',
      iconoConfirmar: 'trash',
      peligro: true
    }).pipe(filter(Boolean), takeUntilDestroyed(this.destroyRef)).subscribe(() =>
      this.ejecutar('eliminarGrupo', this.kafka.eliminarGrupo(groupId), {
        cargando: 'Eliminando consumer group…', error: `No se pudo eliminar el consumer group ${groupId}`
      }, () => {
        this.grupo = null;
        this.cargarGrupos();
        this.enfocar('#kafka-h-grupos');
        return { titulo: 'Consumer group eliminado', detalle: groupId };
      }));
  }

  claseEstado(estado: string): string {
    switch (estado) {
      case 'STABLE': return 'badge-resuelto';
      case 'EMPTY': return 'badge-inactiva';
      case 'DEAD': return 'badge-error';
      default: return 'badge-pendiente';
    }
  }

  etiquetaEstado(estado: string): string {
    switch (estado) {
      case 'STABLE': return 'Estable';
      case 'EMPTY': return 'Sin consumidores';
      case 'DEAD': return 'Eliminado';
      case 'PREPARING_REBALANCE':
      case 'COMPLETING_REBALANCE': return 'Rebalanceando';
      case 'UNKNOWN': return 'Desconocido';
      default: return estado;
    }
  }

  /* ================= utilidades ================= */

  /**
   * Ejecuta una escritura: marca la acción en curso (evita el doble envío), muestra un toast
   * "cargando" y lo reemplaza por el éxito (título humano + detalle técnico) o por el error.
   */
  private ejecutar<T>(
    accion: AccionKafka,
    obs: Observable<T>,
    textos: { cargando: string; error: string },
    exito: (r: T) => { titulo: string; detalle?: string }
  ): void {
    if (this.procesando) return;
    this.accionEnCurso.set(accion);
    const id = this.notificaciones.cargando(textos.cargando);
    let resuelto = false;
    obs.pipe(
      finalize(() => {
        this.accionEnCurso.set(null);
        if (!resuelto) this.notificaciones.cerrar(id);
      }),
      takeUntilDestroyed(this.destroyRef)
    ).subscribe({
      next: r => {
        resuelto = true;
        const m = exito(r);
        this.notificaciones.exito(m.titulo, m.detalle, { id });
      },
      error: err => {
        resuelto = true;
        this.notificaciones.errorHttp(textos.error, err, SERVICIO, { id });
      }
    });
  }

  private enfocar(selector: string): void {
    afterNextRender(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus({ preventScroll: false }),
      { injector: this.injector });
  }

  private focoDentro(selector: string): boolean {
    if (typeof document === 'undefined') return false;
    return !!this.host.nativeElement.querySelector(selector)?.contains(document.activeElement);
  }

  /** Devuelve el foco al botón "Ver" de la fila de origen (o al encabezado de la tabla). */
  private enfocarBotonVer(tipo: 'topico' | 'grupo', clave: string): void {
    const boton = Array.from(this.host.nativeElement.querySelectorAll<HTMLElement>(`[data-ver-${tipo}]`))
      .find(b => b.getAttribute(`data-ver-${tipo}`) === clave);
    if (boton) boton.focus();
    else this.enfocar(tipo === 'topico' ? '#kafka-h-topicos' : '#kafka-h-grupos');
  }

  private mensajeError(err: unknown): string {
    return mensajeErrorBackend(err, SERVICIO);
  }
}
