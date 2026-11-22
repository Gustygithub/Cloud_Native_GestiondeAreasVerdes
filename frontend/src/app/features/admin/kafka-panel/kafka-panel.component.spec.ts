import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { of } from 'rxjs';

import { KafkaPanelComponent } from './kafka-panel.component';
import { TopicoDetalle } from '../../../core/models/kafka.model';
import { ConfirmacionService, NotificacionesService, mensajeErrorBackend } from '../../../shared/feedback';
import { crearConfirmacionFalsa, crearNotificacionesFalso } from '../../../shared/feedback/feedback.testing';

const BASE = 'http://localhost:8085/api/kafka';

/** Misma forma que TopicDetalleResponse de ms-kafka-admin. */
const detalle = (nombre: string, protegido: boolean): TopicoDetalle => ({
  nombre, topicId: 'id-' + nombre, interno: false, protegido, particiones: 6, factorReplicacion: 3, mensajesTotales: 10,
  detalleParticiones: [{ particion: 0, lider: 1, replicas: [1, 2, 3], isr: [1, 2], offsetInicio: 0, offsetFin: 10, mensajes: 10 }],
  configs: [
    { nombre: 'retention.ms', valor: '604800000', origen: 'DYNAMIC_TOPIC_CONFIG', porDefecto: false, sensible: false },
    { nombre: 'cleanup.policy', valor: 'delete', origen: 'DEFAULT_CONFIG', porDefecto: true, sensible: false }
  ]
});

describe('KafkaPanelComponent', () => {
  let component: KafkaPanelComponent;
  let fixture: ComponentFixture<KafkaPanelComponent>;
  let http: HttpTestingController;
  let notif: jasmine.SpyObj<NotificacionesService>;
  let confirmacion: jasmine.SpyObj<ConfirmacionService>;

  beforeEach(async () => {
    notif = crearNotificacionesFalso();
    confirmacion = crearConfirmacionFalsa(true);
    await TestBed.configureTestingModule({
      imports: [KafkaPanelComponent],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        { provide: NotificacionesService, useValue: notif },
        { provide: ConfirmacionService, useValue: confirmacion }
      ]
    }).compileComponents();

    fixture = TestBed.createComponent(KafkaPanelComponent);
    component = fixture.componentInstance;
    http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
  });

  afterEach(() => fixture.destroy());

  const cargarInicial = () => {
    // ClusterResponse(clusterId, controller, cantidadBrokers, brokers)
    http.expectOne(`${BASE}/cluster`).flush({
      clusterId: 'abc', controller: { id: 2, host: 'kafka-2', port: 29092, rack: null }, cantidadBrokers: 2,
      brokers: [{ id: 1, host: 'kafka-1', port: 29092, rack: null }, { id: 2, host: 'kafka-2', port: 29092, rack: null }]
    });
    // TopicResumenResponse(nombre, particiones, factorReplicacion, interno, protegido)
    http.expectOne(r => r.url === `${BASE}/topics`).flush([
      { nombre: 'areasverdes.reportes.eventos', particiones: 6, factorReplicacion: 3, interno: false, protegido: true },
      { nombre: '__consumer_offsets', particiones: 50, factorReplicacion: 3, interno: true, protegido: true }
    ]);
    http.expectOne(`${BASE}/consumer-groups`).flush([
      { groupId: 'metricas-tiempo-real', estado: 'STABLE', miembros: 3, lagTotal: 4 }
    ]);
    // VerificacionPlataformaResponse
    http.expectOne(`${BASE}/topics/plataforma/verificacion`).flush({
      cumple: false,
      topicos: [
        { nombre: 'areasverdes.reportes.eventos', existe: true, cumple: true, diferencias: [] },
        {
          nombre: 'areasverdes.reportes.eventos.DLT', existe: true, cumple: false,
          diferencias: [{ propiedad: "particiones (iguales al origen 'areasverdes.reportes.eventos')", esperado: '6', actual: '3' }]
        },
        { nombre: 'areasverdes.metricas.area', existe: false, cumple: false, diferencias: [{ propiedad: 'existe', esperado: 'sí', actual: 'no' }] }
      ]
    });
    fixture.detectChanges();
  };

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('carga clúster, tópicos (ocultando internos) y consumer groups', () => {
    cargarInicial();
    expect(component.cluster?.brokers.length).toBe(2);
    expect(component.topicosVisibles.map(t => t.nombre)).toEqual(['areasverdes.reportes.eventos']);
    component.mostrarInternos = true;
    expect(component.topicosVisibles.length).toBe(2);
    expect(fixture.nativeElement.textContent).toContain('metricas-tiempo-real');
    expect(component.controladorId).toBe(2);
    expect(fixture.nativeElement.querySelector('.broker.controlador')?.textContent).toContain('Broker 2');
  });

  it('muestra la verificación del contrato con OK y diferencias', () => {
    cargarInicial();
    const card: HTMLElement = fixture.nativeElement.querySelector('.verificacion');
    const texto = card.textContent ?? '';
    expect(component.topicosFueraDeContrato).toBe(2);
    expect(texto).toContain('2 con diferencias');
    expect(texto).toContain('OK');
    expect(texto).toContain('No existe');
    expect(texto).toContain("particiones (iguales al origen 'areasverdes.reportes.eventos')");
    expect(texto).toMatch(/6\s*→\s*3/);

    component.verificarContrato();
    http.expectOne(`${BASE}/topics/plataforma/verificacion`).flush(
      { timestamp: '2026-11-07T10:00:00Z', status: 503, error: 'Service Unavailable', message: 'El clúster Kafka no respondió en 5000 ms' },
      { status: 503, statusText: 'Service Unavailable' });
    fixture.detectChanges();
    expect(component.errorVerificacion).toBe('Kafka no disponible: El clúster Kafka no respondió en 5000 ms');
  });

  it('muestra legible el 409 de tópico protegido que responde el backend', () => {
    cargarInicial();
    component.topico = detalle('libre', false);
    component.eliminarTopico();
    expect(confirmacion.confirmar).toHaveBeenCalledWith(jasmine.objectContaining({
      titulo: 'Eliminar tópico', peligro: true, textoConfirmar: 'Eliminar tópico'
    }));
    expect(component.accionEnCurso()).toBe('eliminarTopico');
    expect(notif.cargando).toHaveBeenCalledWith('Eliminando tópico…');
    http.expectOne(r => r.method === 'DELETE' && r.url === `${BASE}/topics/libre`).flush(
      { timestamp: '2026-11-07T10:00:00Z', status: 409, error: 'Conflict', message: "'libre' es parte de la plataforma de streaming (kafka-admin.protegidos): no se puede eliminar" },
      { status: 409, statusText: 'Conflict' });
    expect(component.accionEnCurso()).toBeNull();
    const [titulo, err, servicio, opciones] = notif.errorHttp.calls.mostRecent().args;
    expect(titulo).toBe('No se pudo eliminar el tópico libre');
    expect(servicio).toBe('ms-kafka-admin');
    expect(opciones).toEqual({ id: 1 });
    expect(mensajeErrorBackend(err, 'ms-kafka-admin'))
      .toBe("Operación rechazada: 'libre' es parte de la plataforma de streaming (kafka-admin.protegidos): no se puede eliminar");
  });

  it('muestra "Eliminando…" con aria-busy y deshabilita las demás acciones mientras procesa', () => {
    cargarInicial();
    component.topico = detalle('libre', false);
    fixture.detectChanges();
    component.eliminarTopico();
    fixture.detectChanges();
    const boton: HTMLButtonElement = fixture.nativeElement.querySelector('.zona-peligro .btn-danger');
    expect(boton.textContent).toContain('Eliminando…');
    expect(boton.getAttribute('aria-busy')).toBe('true');
    expect(boton.disabled).toBeTrue();
    // Un segundo intento no abre otra confirmación ni otra petición.
    component.eliminarTopico();
    expect(confirmacion.confirmar).toHaveBeenCalledTimes(1);
    http.expectOne(r => r.method === 'DELETE').flush(null);
    expect(notif.exito).toHaveBeenCalledWith('Tópico eliminado', 'libre', { id: 1 });
    expect(component.topico).toBeNull();
    http.expectOne(r => r.url === `${BASE}/topics`).flush([]);
  });

  it('muestra el detalle real del tópico y no elimina un tópico protegido', () => {
    cargarInicial();
    component.seleccionarTopico('areasverdes.reportes.eventos');
    http.expectOne(`${BASE}/topics/areasverdes.reportes.eventos`).flush(detalle('areasverdes.reportes.eventos', true));
    fixture.detectChanges();
    expect(component.retentionMs).toBe('604800000');
    expect(component.cleanupPolicy).toBe('delete');
    expect(component.nuevasParticiones).toBe(7);
    expect(component.isrIncompleto(component.topico!.detalleParticiones[0])).toBeTrue();
    const texto: string = fixture.nativeElement.textContent;
    expect(texto).toContain('retention.ms');
    expect(texto).toContain('Retención (ms)');
    expect(texto).toContain('604800000');
    expect(texto).not.toContain('[object Object]');

    component.eliminarTopico();
    expect(confirmacion.confirmar).not.toHaveBeenCalled();
    expect(notif.advertencia.calls.mostRecent().args[1]).toContain('plataforma');
    http.expectNone(r => r.method === 'DELETE');
  });

  it('no elimina el tópico si el usuario cancela la confirmación', () => {
    cargarInicial();
    component.topico = detalle('libre', false);
    confirmacion.confirmar.and.returnValue(of(false));
    component.eliminarTopico();
    expect(confirmacion.confirmar).toHaveBeenCalled();
    expect(component.accionEnCurso()).toBeNull();
    http.expectNone(r => r.method === 'DELETE');
  });

  it('valida retention.ms, envía el mapa plano en el PATCH y recarga el detalle', () => {
    cargarInicial();
    component.topico = detalle('t', false);
    component.retentionMs = 'abc';
    fixture.detectChanges();
    expect(component.errorRetention).toContain('milisegundos');
    const input: HTMLInputElement = fixture.nativeElement.querySelector('#kafka-in-retention');
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(input.getAttribute('aria-describedby')).toContain('kafka-err-retention');
    expect(fixture.nativeElement.querySelector('#kafka-err-retention')?.textContent).toContain('-1');
    component.guardarConfigs();
    http.expectNone(`${BASE}/topics/t/configs`);

    component.retentionMs = '86400000';
    component.cleanupPolicy = 'compact';
    component.guardarConfigs();
    const req = http.expectOne(`${BASE}/topics/t/configs`);
    expect(req.request.body).toEqual({ 'cleanup.policy': 'compact', 'retention.ms': '86400000' });
    req.flush({ topico: 't', aplicadas: { 'cleanup.policy': 'compact', 'retention.ms': '86400000' }, restablecidas: [] });
    expect(notif.exito).toHaveBeenCalledWith('Configuración guardada', 't: cleanup.policy, retention.ms', { id: 1 });
    http.expectOne(`${BASE}/topics/t`).flush(detalle('t', false));
    expect(component.topico?.particiones).toBe(6);
  });

  it('en un tópico protegido no envía cleanup.policy (el backend respondería 409) y solo manda lo que cambió', () => {
    cargarInicial();
    component.topico = detalle('areasverdes.reportes.eventos', true);
    component.cleanupPolicy = 'compact';
    component.retentionMs = '604800000';
    fixture.detectChanges();
    expect(component.hayCambiosConfig).toBeFalse();
    const guardar: HTMLButtonElement = fixture.nativeElement.querySelector('.detalle-topico form [type=submit].btn-primary');
    expect(guardar.disabled).toBeTrue();
    expect(guardar.getAttribute('aria-describedby')).toBe('kafka-ayuda-sin-cambios');
    expect(fixture.nativeElement.querySelector('#kafka-ayuda-sin-cambios')?.textContent).toContain('Sin cambios');
    component.guardarConfigs();
    http.expectNone(`${BASE}/topics/areasverdes.reportes.eventos/configs`);
    expect(notif.info).toHaveBeenCalledWith('No hay cambios que guardar', jasmine.any(String));

    component.retentionMs = '86400000';
    component.guardarConfigs();
    const req = http.expectOne(`${BASE}/topics/areasverdes.reportes.eventos/configs`);
    expect(req.request.body).toEqual({ 'retention.ms': '86400000' });
  });

  it('aumenta particiones enviando {total} y recarga el detalle', () => {
    cargarInicial();
    component.topico = detalle('t', false);
    component.nuevasParticiones = 8;
    component.aumentarParticiones();
    expect(confirmacion.confirmar).toHaveBeenCalledWith(jasmine.objectContaining({
      peligro: true, textoConfirmar: 'Aumentar a 8 particiones'
    }));
    const req = http.expectOne(`${BASE}/topics/t/particiones`);
    expect(req.request.body).toEqual({ total: 8 });
    req.flush({ nombre: 't', particionesAnteriores: 6, particionesActuales: 8, dltAmpliada: 't.DLT' });
    const [titulo, texto] = notif.exito.calls.mostRecent().args;
    expect(titulo).toBe('Particiones aumentadas');
    expect(texto).toContain('6 a 8');
    expect(texto).toContain('t.DLT');
    http.expectOne(`${BASE}/topics/t`).flush(detalle('t', false));
    http.expectOne(r => r.url === `${BASE}/topics`).flush([]);
  });

  it('resetea offsets solo tras confirmar', () => {
    cargarInicial();
    component.seleccionarGrupo('metricas-tiempo-real');
    // ConsumerGroupDetalleResponse / OffsetParticionResponse(topico, particion, offsetComprometido, logEndOffset, lag)
    http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real`).flush({
      groupId: 'metricas-tiempo-real', estado: 'EMPTY', coordinador: '1@kafka-1:29092', estrategiaAsignacion: null, miembros: [],
      offsets: [{ topico: 'areasverdes.reportes.eventos', particion: 0, offsetComprometido: 5, logEndOffset: 9, lag: 4 }],
      lagTotal: 4
    });
    fixture.detectChanges();
    expect(component.resetTopico).toBe('areasverdes.reportes.eventos');
    expect(fixture.nativeElement.textContent).toContain('1@kafka-1:29092');

    component.resetEstrategia = 'OFFSET';
    component.resetValor = 3;
    component.resetearOffsets();
    expect(confirmacion.confirmar.calls.mostRecent().args[0].mensaje).toContain('Al offset 3');
    const req = http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real/reset-offsets`);
    expect(req.request.body).toEqual({ topico: 'areasverdes.reportes.eventos', estrategia: 'OFFSET', valor: '3', crearSiNoExiste: false });
    // ResetOffsetsResponse(groupId, topico, estrategia, particiones)
    req.flush({
      groupId: 'metricas-tiempo-real', topico: 'areasverdes.reportes.eventos', estrategia: 'OFFSET',
      particiones: [{ particion: 0, offsetAnterior: 5, offsetNuevo: 3 }, { particion: 1, offsetAnterior: null, offsetNuevo: 3 }]
    });
    expect(notif.exito).toHaveBeenCalledWith('Offsets reiniciados', 'metricas-tiempo-real en areasverdes.reportes.eventos: 2 particiones.', { id: 1 });
  });

  it('describe la estrategia en lenguaje humano en la confirmación del reset', () => {
    cargarInicial();
    component.seleccionarGrupo('metricas-tiempo-real');
    http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real`).flush({
      groupId: 'metricas-tiempo-real', estado: 'EMPTY', coordinador: null, estrategiaAsignacion: null, miembros: [],
      offsets: [{ topico: 'areasverdes.reportes.eventos', particion: 0, offsetComprometido: 5, logEndOffset: 9, lag: 4 }], lagTotal: 4
    });
    confirmacion.confirmar.and.returnValue(of(false));
    component.resetearOffsets();
    const opciones = confirmacion.confirmar.calls.mostRecent().args[0];
    expect(opciones.mensaje).toContain('los mensajes ya procesados se volverán a procesar');
    expect(opciones.mensaje).not.toContain('EARLIEST');
    http.expectNone(r => r.url.endsWith('reset-offsets'));
  });

  it('con consumidores conectados deshabilita resetear y eliminar grupo y explica el motivo', () => {
    cargarInicial();
    component.seleccionarGrupo('metricas-tiempo-real');
    http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real`).flush({
      groupId: 'metricas-tiempo-real', estado: 'STABLE', coordinador: null, estrategiaAsignacion: null,
      miembros: [{ memberId: 'a', clientId: 'ms-metricas-0', host: '/10.0.0.1', asignaciones: [] }],
      offsets: [{ topico: 'areasverdes.reportes.eventos', particion: 0, offsetComprometido: 5, logEndOffset: 9, lag: 4 }], lagTotal: 4
    });
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('#kafka-nota-grupo-activo')?.textContent).toContain('Hay 1 consumidor conectado');
    const botones = Array.from(el.querySelectorAll<HTMLButtonElement>('.detalle-grupo .acciones button'));
    expect(botones.length).toBe(2);
    for (const b of botones) {
      expect(b.disabled).toBeTrue();
      expect(b.getAttribute('aria-describedby')).toBe('kafka-nota-grupo-activo');
    }
    expect(el.textContent).toContain('Estable');
    component.eliminarGrupo();
    expect(confirmacion.confirmar).not.toHaveBeenCalled();
  });

  it('valida el nombre del tópico junto al campo y no permite crear con errores', () => {
    cargarInicial();
    const el: HTMLElement = fixture.nativeElement;
    const crear = () => el.querySelector<HTMLButtonElement>('.sub-form [type=submit]')!;
    expect(crear().disabled).toBeTrue();
    expect(crear().getAttribute('aria-describedby')).toBe('kafka-ayuda-nombre');

    component.nuevoNombre = 'con espacios';
    component.tocar('nombre');
    fixture.detectChanges();
    const input = el.querySelector<HTMLInputElement>('#kafka-in-nombre')!;
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(el.querySelector('#kafka-err-nombre')?.textContent).toContain('Solo letras');
    expect(crear().disabled).toBeTrue();

    component.nuevoNombre = 'nuevo.topico';
    fixture.detectChanges();
    expect(crear().disabled).toBeFalse();
    component.crearTopico();
    expect(notif.cargando).toHaveBeenCalledWith('Creando tópico…');
    http.expectOne(r => r.method === 'POST' && r.url === `${BASE}/topics`).flush({ nombre: 'nuevo.topico' });
    expect(notif.exito).toHaveBeenCalledWith('Tópico creado', 'nuevo.topico', { id: 1 });
    http.expectOne(r => r.url === `${BASE}/topics`).flush([]);
    http.expectOne(`${BASE}/topics/nuevo.topico`).flush(detalle('nuevo.topico', false));
  });

  it('avisa en vez de salir en silencio si las particiones no aumentan', () => {
    cargarInicial();
    component.topico = detalle('t', false);
    component.nuevasParticiones = 6;
    fixture.detectChanges();
    const ayuda: HTMLElement = fixture.nativeElement.querySelector('#kafka-ayuda-particiones');
    expect(ayuda.textContent).toContain('mayor que 6');
    component.aumentarParticiones();
    expect(notif.advertencia).toHaveBeenCalledWith('Indica cuántas particiones quieres', 'Debe ser mayor que 6.');
    expect(confirmacion.confirmar).not.toHaveBeenCalled();
  });

  // refrescarDinamico() es lo que ejecuta el timer de 5 s (filtrado por autoActualizar).
  const refrescar = () => component['refrescarDinamico']();

  it('en el refresco automático avisa con un toast único, reintentable, y pausa tras 3 fallos', () => {
    cargarInicial();
    const fallar = () => {
      refrescar();
      http.expectOne(`${BASE}/consumer-groups`).flush({ message: 'caído' }, { status: 503, statusText: 'Service Unavailable' });
    };
    fallar(); fallar(); fallar();
    expect(notif.error).toHaveBeenCalledTimes(3);
    const [titulo, texto, opciones] = notif.error.calls.mostRecent().args;
    expect(titulo).toBe('No se pudieron actualizar los consumer groups');
    expect(texto).toContain('Se pausó la auto-actualización');
    expect(opciones?.id).toBe('kafka-refresco');
    expect(opciones?.accion?.etiqueta).toBe('Reintentar');
    expect(component.autoActualizar).toBeFalse();
    expect(component.errorCarga).toBe('');
    // "Reintentar" relanza la carga completa.
    opciones!.accion!.alHacer();
    cargarInicial();
    expect(notif.cerrar).toHaveBeenCalledWith('kafka-refresco');
    expect(component.autoActualizar).toBeFalse(); // reactivarla queda en manos del usuario
  });

  it('si el tópico abierto desaparece durante el refresco, cierra el detalle y avisa', () => {
    cargarInicial();
    component.topico = detalle('libre', false);
    refrescar();
    http.expectOne(`${BASE}/consumer-groups`).flush([]);
    http.expectOne(`${BASE}/topics/libre`).flush({ message: 'no existe' }, { status: 404, statusText: 'Not Found' });
    expect(component.topico).toBeNull();
    expect(notif.info).toHaveBeenCalledWith('El tópico libre ya no existe', jasmine.stringContaining('otra persona'));
  });

  it('si falla el refresco del detalle abierto anuncia solo el primer fallo, pausa tras 3 y cierra el toast al recuperarse', () => {
    cargarInicial();
    component.topico = detalle('libre', false);
    const fallarDetalle = () => {
      refrescar();
      http.expectOne(`${BASE}/consumer-groups`).flush([]);
      http.expectOne(`${BASE}/topics/libre`).flush({ message: 'caído' }, { status: 503, statusText: 'x' });
    };
    fallarDetalle(); fallarDetalle(); fallarDetalle();
    const llamadas = notif.error.calls.all().map(c => c.args);
    expect(llamadas.length).toBe(3);
    expect(llamadas.map(([, , o]) => o?.id)).toEqual(['kafka-refresco-topico', 'kafka-refresco-topico', 'kafka-refresco-topico']);
    expect(llamadas.map(([, , o]) => o?.anunciar)).toEqual([true, false, true]); // 1.º fallo y la pausa
    expect(llamadas[2][1]).toContain('Se pausó la auto-actualización');
    expect(component.autoActualizar).toBeFalse();

    refrescar();
    http.expectOne(`${BASE}/consumer-groups`).flush([]);
    http.expectOne(`${BASE}/topics/libre`).flush(detalle('libre', false));
    expect(notif.cerrar).toHaveBeenCalledWith('kafka-refresco-topico');
  });

  it('"Crear tópico" no se deshabilita por un error que aún no se ve: al pulsarlo lo muestra', () => {
    cargarInicial();
    component.nuevoNombre = 'con espacios';
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const crear = el.querySelector<HTMLButtonElement>('.sub-form [type=submit]')!;
    expect(crear.disabled).toBeFalse();
    component.crearTopico();
    fixture.detectChanges();
    expect(el.querySelector('#kafka-err-nombre')?.textContent).toContain('Solo letras');
    expect(crear.disabled).toBeTrue();
    expect(crear.getAttribute('aria-describedby')).toBe('kafka-err-nombre');
    http.expectNone(r => r.method === 'POST');
  });

  it('muestra un banner con "Reintentar" si falla la carga inicial y lo limpia al recuperarse', () => {
    http.expectOne(`${BASE}/cluster`).flush({}, { status: 503, statusText: 'x' });
    http.expectOne(r => r.url === `${BASE}/topics`).flush({ message: 'sin clúster' }, { status: 503, statusText: 'x' });
    http.expectOne(`${BASE}/consumer-groups`).flush([]);
    http.expectOne(`${BASE}/topics/plataforma/verificacion`).flush({ cumple: true, topicos: [] });
    fixture.detectChanges();
    const banner: HTMLElement = fixture.nativeElement.querySelector('.alerta-carga');
    expect(banner.textContent).toContain('sin clúster');
    banner.querySelector<HTMLButtonElement>('button')!.click();
    cargarInicial();
    expect(component.errorCarga).toBe('');
    expect(fixture.nativeElement.querySelector('.alerta-carga')).toBeNull();
  });

  it('deriva el consumidor de cada partición desde miembros[].asignaciones', () => {
    cargarInicial();
    component.seleccionarGrupo('metricas-tiempo-real');
    http.expectOne(`${BASE}/consumer-groups/metricas-tiempo-real`).flush({
      groupId: 'metricas-tiempo-real', estado: 'STABLE', coordinador: '2@kafka-2:29092', estrategiaAsignacion: 'cooperative-sticky',
      miembros: [
        { memberId: 'a', clientId: 'ms-metricas-0', host: '/10.0.0.1', asignaciones: [{ topico: 'areasverdes.reportes.eventos', particion: 0 }] },
        { memberId: 'b', clientId: 'ms-metricas-1', host: '/10.0.0.2', asignaciones: [{ topico: 'areasverdes.reportes.eventos', particion: 1 }] }
      ],
      offsets: [
        { topico: 'areasverdes.reportes.eventos', particion: 0, offsetComprometido: 5, logEndOffset: 9, lag: 4 },
        { topico: 'areasverdes.reportes.eventos', particion: 1, offsetComprometido: 7, logEndOffset: 7, lag: 0 }
      ],
      lagTotal: 4
    });
    fixture.detectChanges();
    expect(component.consumidorDe(component.grupo!.offsets[1])).toBe('ms-metricas-1');
    const texto: string = fixture.nativeElement.textContent;
    expect(texto).toContain('areasverdes.reportes.eventos-0');
    expect(texto).not.toContain('[object Object]');
  });
});
