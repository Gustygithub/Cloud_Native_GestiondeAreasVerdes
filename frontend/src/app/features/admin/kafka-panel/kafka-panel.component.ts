import { CommonModule } from '@angular/common';
import { Component, DestroyRef, OnInit, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterLink } from '@angular/router';
import { Observable, of, timer } from 'rxjs';
import { catchError, filter } from 'rxjs/operators';
import {
  ClusterInfo, ConfigTopico, ConsumerGroupDetalle, ConsumerGroupResumen, EstrategiaReset, OffsetParticionGrupo,
  ParticionInfo, TopicoDetalle, TopicoResumen, VerificacionPlataforma
} from '../../../core/models/kafka.model';
import { KafkaAdminService } from '../../../core/services/kafka-admin.service';
import { IconComponent } from '../../../shared/icon/icon.component';
import { mensajeErrorBackend } from '../../../core/services/mensaje-error';

const INTERVALO_AUTO_MS = 5000;

/** Políticas de limpieza aceptadas por Kafka para cleanup.policy. */
export const POLITICAS_LIMPIEZA = ['delete', 'compact', 'compact,delete'];

/**
 * Panel de administración de Kafka (ms-kafka-admin): clúster, tópicos y consumer groups.
 * Las operaciones destructivas (eliminar tópico/grupo, reset de offsets) piden confirmación.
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
  private readonly destroyRef = inject(DestroyRef);

  readonly politicas = POLITICAS_LIMPIEZA;
  readonly estrategias: { valor: EstrategiaReset; label: string }[] = [
    { valor: 'EARLIEST', label: 'Desde el inicio (earliest)' },
    { valor: 'LATEST', label: 'Desde el final (latest)' },
    { valor: 'OFFSET', label: 'Offset exacto' },
    { valor: 'TIMESTAMP', label: 'Desde una fecha/hora' }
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
  procesando = false;
  error = '';
  info = '';
  errorCluster = '';

  get topicosVisibles(): TopicoResumen[] {
    return this.mostrarInternos ? this.topicos : this.topicos.filter(t => !t.interno && !t.nombre.startsWith('__'));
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

  /** Lo que cambia solo con el tráfico: offsets y lag. */
  private refrescarDinamico(): void {
    this.cargarGrupos();
    if (this.grupo) this.cargarGrupo(this.grupo.groupId, false);
    if (this.topico) this.cargarTopico(this.topico.nombre, false);
  }

  cargarTopicos(): void {
    this.kafka.listarTopicos().subscribe({
      next: t => (this.topicos = t),
      error: err => (this.error = this.mensajeError(err))
    });
  }

  cargarGrupos(fin?: () => void): void {
    this.kafka.listarGrupos().subscribe({
      next: g => { this.grupos = g; fin?.(); },
      error: err => { this.error = this.mensajeError(err); fin?.(); }
    });
  }

  /* ================= Tópicos ================= */

  seleccionarTopico(nombre: string): void {
    this.cargarTopico(nombre, true);
  }

  private cargarTopico(nombre: string, reiniciarFormulario: boolean): void {
    this.kafka.detalleTopico(nombre).subscribe({
      next: d => {
        this.topico = d;
        if (reiniciarFormulario) {
          this.retentionMs = this.valorConfig('retention.ms') ?? '';
          this.cleanupPolicy = this.valorConfig('cleanup.policy') ?? 'delete';
          this.nuevasParticiones = d.particiones + 1;
        }
      },
      error: err => {
        if (!reiniciarFormulario && (err as { status?: number }).status === 404) this.topico = null;
        else this.error = this.mensajeError(err);
      }
    });
  }

  cerrarTopico(): void { this.topico = null; }

  configsOrdenadas(configs: ConfigTopico[]): ConfigTopico[] {
    return [...configs].sort((a, b) => a.nombre.localeCompare(b.nombre));
  }

  mensajesParticion(p: ParticionInfo): number { return p.mensajes ?? Math.max(0, p.offsetFin - p.offsetInicio); }

  isrIncompleto(p: ParticionInfo): boolean { return p.lider === null || p.isr.length < p.replicas.length; }

  /**
   * PATCH con solo las claves que cambiaron: en los tópicos protegidos el backend rechaza (409)
   * cualquier cambio de cleanup.policy, aunque sea al mismo valor.
   */
  guardarConfigs(): void {
    if (!this.topico) return;
    const configs: Record<string, string> = {};
    if (!this.topico.protegido && this.cleanupPolicy !== (this.valorConfig('cleanup.policy') ?? 'delete')) {
      configs['cleanup.policy'] = this.cleanupPolicy;
    }
    const retention = String(this.retentionMs).trim();
    if (retention) {
      if (!/^-?\d+$/.test(retention) || Number(retention) < -1) {
        this.error = 'retention.ms debe ser un entero en milisegundos (-1 = sin límite).';
        return;
      }
      if (retention !== this.valorConfig('retention.ms')) configs['retention.ms'] = retention;
    }
    if (Object.keys(configs).length === 0) {
      this.info = 'No hay cambios de configuración que guardar.';
      return;
    }
    const nombre = this.topico.nombre;
    this.ejecutar(this.kafka.actualizarConfigs(nombre, configs), r => {
      // La respuesta (ConfigsActualizadasResponse) no trae el detalle: se vuelve a leer.
      this.cargarTopico(nombre, true);
      if (this.topico?.protegido) this.verificarContrato();
      const aplicadas = Object.keys(r.aplicadas ?? {});
      const restablecidas = r.restablecidas ?? [];
      return `Configuración de ${r.topico} actualizada (${aplicadas.join(', ') || 'sin cambios'}` +
        `${restablecidas.length ? '; restablecidas: ' + restablecidas.join(', ') : ''}).`;
    });
  }

  aumentarParticiones(): void {
    if (!this.topico || !this.nuevasParticiones) return;
    if (this.topico.protegido) {
      this.error = `${this.topico.nombre} es parte de la plataforma de streaming: sus particiones las fija el contrato de tópicos.`;
      return;
    }
    const actual = this.topico.particiones;
    const nuevas = Number(this.nuevasParticiones);
    if (nuevas <= actual) {
      this.error = `Kafka solo permite aumentar particiones (actual: ${actual}).`;
      return;
    }
    if (!confirm(`¿Aumentar ${this.topico.nombre} de ${actual} a ${nuevas} particiones? ` +
      'No se puede revertir y cambia a qué partición van las keys nuevas (el orden por área se mantiene solo hacia adelante).')) {
      return;
    }
    const nombre = this.topico.nombre;
    this.ejecutar(this.kafka.aumentarParticiones(nombre, nuevas), r => {
      this.cargarTopico(nombre, true);
      this.cargarTopicos();
      return `${r.nombre} pasó de ${r.particionesAnteriores} a ${r.particionesActuales} particiones` +
        (r.dltAmpliada ? `; también se amplió su DLT ${r.dltAmpliada} al mismo total.` : '.');
    });
  }

  eliminarTopico(): void {
    if (!this.topico) return;
    const nombre = this.topico.nombre;
    if (this.topico.protegido) {
      this.error = `${nombre} es parte de la plataforma de streaming: ms-kafka-admin no permite eliminarlo.`;
      return;
    }
    if (!confirm(`¿Eliminar el tópico ${nombre}? Se pierden todos sus mensajes. Esta acción no se puede deshacer.`)) return;
    this.ejecutar(this.kafka.eliminarTopico(nombre), () => {
      this.topico = null;
      this.cargarTopicos();
      return `Tópico ${nombre} eliminado.`;
    });
  }

  crearTopico(): void {
    const nombre = this.nuevoNombre.trim();
    if (!/^[a-zA-Z0-9._-]{1,249}$/.test(nombre)) {
      this.error = 'Nombre inválido: solo letras, números, ".", "_" y "-" (máx. 249).';
      return;
    }
    if (this.nuevoParticiones < 1 || this.nuevoRf < 1) {
      this.error = 'Particiones y factor de replicación deben ser al menos 1.';
      return;
    }
    const configs: Record<string, string> = { 'cleanup.policy': this.nuevoCleanup };
    if (String(this.nuevoRetention).trim()) configs['retention.ms'] = String(this.nuevoRetention).trim();
    this.ejecutar(this.kafka.crearTopico({
      nombre, particiones: Number(this.nuevoParticiones), factorReplicacion: Number(this.nuevoRf), configs
    }), () => {
      this.nuevoNombre = '';
      this.nuevoRetention = '';
      this.cargarTopicos();
      this.seleccionarTopico(nombre);
      return `Tópico ${nombre} creado.`;
    });
  }

  /* ================= Consumer groups ================= */

  seleccionarGrupo(groupId: string): void {
    this.cargarGrupo(groupId, true);
  }

  private cargarGrupo(groupId: string, reiniciarFormulario: boolean): void {
    this.kafka.detalleGrupo(groupId).subscribe({
      next: g => {
        this.grupo = g;
        if (reiniciarFormulario || !this.topicosDelGrupo.includes(this.resetTopico)) {
          this.resetTopico = this.topicosDelGrupo[0] ?? '';
        }
      },
      error: err => {
        if (!reiniciarFormulario && (err as { status?: number }).status === 404) this.grupo = null;
        else this.error = this.mensajeError(err);
      }
    });
  }

  cerrarGrupo(): void { this.grupo = null; }

  resetearOffsets(): void {
    if (!this.grupo || !this.resetTopico) return;
    // ResetOffsetsRequest.valor es String en el backend: offset absoluto o epoch millis.
    let valor: string | null = null;
    if (this.resetEstrategia === 'OFFSET') {
      if (this.resetValor === null || this.resetValor < 0) { this.error = 'Indica un offset mayor o igual a 0.'; return; }
      valor = String(Math.trunc(Number(this.resetValor)));
    } else if (this.resetEstrategia === 'TIMESTAMP') {
      const ms = Date.parse(this.resetFecha);
      if (Number.isNaN(ms)) { this.error = 'Indica una fecha y hora válidas.'; return; }
      valor = String(ms);
    }
    const { groupId } = this.grupo;
    const topico = this.resetTopico;
    const aviso = this.grupoActivo
      ? '\n\nEl grupo tiene consumidores activos: Kafka rechazará el reset hasta que se detengan.' : '';
    if (!confirm(`¿Resetear los offsets de ${groupId} en ${topico} (${this.resetEstrategia})? ` +
      `Los mensajes podrían reprocesarse u omitirse.${aviso}`)) {
      return;
    }
    const solicitud = { topico, estrategia: this.resetEstrategia, valor, crearSiNoExiste: this.resetCrearGrupo };
    this.ejecutar(this.kafka.resetOffsets(groupId, solicitud), r => {
      this.cargarGrupo(groupId, false);
      this.cargarGrupos();
      return `Offsets de ${groupId} en ${topico} reseteados (${r.particiones?.length ?? 0} particiones).`;
    });
  }

  eliminarGrupo(): void {
    if (!this.grupo) return;
    const { groupId } = this.grupo;
    if (!confirm(`¿Eliminar el consumer group ${groupId}? Se pierden sus offsets confirmados. Esta acción no se puede deshacer.`)) return;
    this.ejecutar(this.kafka.eliminarGrupo(groupId), () => {
      this.grupo = null;
      this.cargarGrupos();
      return `Consumer group ${groupId} eliminado.`;
    });
  }

  claseEstado(estado: string): string {
    switch (estado) {
      case 'STABLE': return 'badge-resuelto';
      case 'EMPTY': return 'badge-inactiva';
      case 'DEAD': return 'badge-error';
      default: return 'badge-pendiente';
    }
  }

  /* ================= utilidades ================= */

  private ejecutar<T>(obs: Observable<T>, exito: (r: T) => string): void {
    this.procesando = true;
    this.error = '';
    this.info = '';
    obs.subscribe({
      next: r => { this.info = exito(r); this.procesando = false; },
      error: err => { this.error = this.mensajeError(err); this.procesando = false; }
    });
  }

  private mensajeError(err: unknown): string {
    return mensajeErrorBackend(err, 'ms-kafka-admin');
  }
}
