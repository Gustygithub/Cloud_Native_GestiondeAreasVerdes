import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { MsalService } from '@azure/msal-angular';
import { Observable, of, throwError } from 'rxjs';

import { AdminComponent } from './admin.component';
import { AreaVerdeService } from '../../core/services/area-verde.service';
import { MantenimientoService } from '../../core/services/mantenimiento.service';
import { ReporteService } from '../../core/services/reporte.service';
import { AreaVerde, MantenimientoResponse, ReporteResponse } from '../../core/models/reporte.model';
import { ConfirmacionService, NotificacionesService } from '../../shared/feedback';
import { crearConfirmacionFalsa, crearNotificacionesFalso } from '../../shared/feedback/feedback.testing';

const msalStub = { provide: MsalService, useValue: { instance: { getActiveAccount: () => null, getAllAccounts: () => [] } } };

describe('AdminComponent', () => {
  let component: AdminComponent;
  let fixture: ComponentFixture<AdminComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AdminComponent],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        // AreaVerdeService -> AuthService -> MsalService: basta un stub sin cuentas.
        msalStub,
        { provide: NotificacionesService, useValue: crearNotificacionesFalso() },
        { provide: ConfirmacionService, useValue: crearConfirmacionFalsa() }
      ]
    })
    .compileComponents();

    fixture = TestBed.createComponent(AdminComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('muestra accesos rápidos a Métricas y Kafka con íconos SVG y sin emojis', () => {
    const el = fixture.nativeElement as HTMLElement;
    const enlaces = Array.from(el.querySelectorAll<HTMLAnchorElement>('a.acceso')).map(a => a.getAttribute('href'));
    expect(enlaces).toEqual(['/admin/metricas', '/admin/kafka']);
    expect(el.querySelectorAll('.stat-card app-icon').length).toBe(4);
    expect(/[\u{1F300}-\u{1FAFF}\u{2600}-\u{27BF}]/u.test(el.textContent ?? '')).toBeFalse();
  });
});

describe('AdminComponent · retroalimentación de acciones', () => {
  let fixture: ComponentFixture<AdminComponent>;
  let c: AdminComponent;
  let notif: jasmine.SpyObj<NotificacionesService>;
  let confirmacion: jasmine.SpyObj<ConfirmacionService>;
  let areas: jasmine.SpyObj<AreaVerdeService>;
  let mant: jasmine.SpyObj<MantenimientoService>;
  let reportes: jasmine.SpyObj<ReporteService>;

  const area: AreaVerde = { id: 1, nombre: 'Plaza Norte', ubicacion: 'Calle 1', tipo: 'PLAZA', estado: 'ACTIVA' };
  const reporte = { id: 10, areaVerdeId: 1, areaVerdeNombre: 'Plaza Norte', descripcion: 'Basura', estado: 'PENDIENTE', mantenimientoId: null } as ReporteResponse;
  const mantenimiento: MantenimientoResponse = {
    id: 5, areaVerdeId: 1, areaVerdeNombre: 'Plaza Norte', fechaProgramada: '2026-12-01', estado: 'PROGRAMADO',
    responsable: null, reportes: [{ id: 10 } as MantenimientoResponse['reportes'][number]]
  };

  async function crear(respuestaConfirmacion = true): Promise<void> {
    notif = crearNotificacionesFalso();
    confirmacion = crearConfirmacionFalsa(respuestaConfirmacion);
    areas = jasmine.createSpyObj<AreaVerdeService>('AreaVerdeService', ['listar', 'crear', 'deshabilitar', 'habilitar']);
    mant = jasmine.createSpyObj<MantenimientoService>('MantenimientoService', ['listar', 'programar', 'actualizarEstado']);
    reportes = jasmine.createSpyObj<ReporteService>('ReporteService', ['listarTodos']);
    areas.listar.and.returnValue(of([area]));
    mant.listar.and.returnValue(of([mantenimiento]));
    reportes.listarTodos.and.returnValue(of([reporte]));

    await TestBed.configureTestingModule({
      imports: [AdminComponent],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideRouter([]), msalStub,
        { provide: NotificacionesService, useValue: notif },
        { provide: ConfirmacionService, useValue: confirmacion },
        { provide: AreaVerdeService, useValue: areas },
        { provide: MantenimientoService, useValue: mant },
        { provide: ReporteService, useValue: reportes }
      ]
    }).compileComponents();
    fixture = TestBed.createComponent(AdminComponent);
    c = fixture.componentInstance;
    fixture.detectChanges();
  }

  const el = () => fixture.nativeElement as HTMLElement;
  const botonProgramar = () => Array.from(el().querySelectorAll<HTMLButtonElement>('button[type=submit]'))
    .find(b => b.textContent?.includes('Programar'))!;

  it('deshabilita "Programar mantenimiento" con el motivo visible y asociado por aria-describedby', async () => {
    await crear();
    expect(c.motivoNoProgramable).toBe('Selecciona un área');
    expect(botonProgramar().disabled).toBeTrue();
    expect(botonProgramar().getAttribute('aria-describedby')).toBe('motivo-mant');
    expect(el().querySelector('#motivo-mant')?.textContent).toContain('Selecciona un área');

    c.mantenimientoAreaId = 1;
    expect(c.motivoNoProgramable).toBe('Elige una fecha');
    c.mantenimientoFecha = '2026-12-01';
    expect(c.motivoNoProgramable).toBe('Marca al menos un reporte pendiente');
    c.toggleReporteSeleccionado(10);
    expect(c.motivoNoProgramable).toBe('');
  });

  it('sin reportes pendientes explica que un ciudadano debe crear uno primero', async () => {
    await crear();
    c.reportesPendientes = [];
    fixture.detectChanges();
    expect(c.motivoNoProgramable).toBe('No hay reportes pendientes que asignar');
    expect(el().textContent).toContain('cuando los vecinos reporten problemas aparecerán aquí');
    expect(el().querySelector('a[href="/reportes"]')).not.toBeNull();
  });

  it('programar sin datos avisa con una advertencia en vez de no hacer nada', async () => {
    await crear();
    c.programarMantenimiento();
    expect(notif.advertencia).toHaveBeenCalledWith('No se puede programar todavía', 'Selecciona un área');
    expect(mant.programar).not.toHaveBeenCalled();
  });

  it('programar pide confirmación, sigue la petición con un toast y limpia el formulario', async () => {
    await crear();
    mant.programar.and.returnValue(of(mantenimiento));
    c.mantenimientoAreaId = 1;
    c.mantenimientoFecha = '2026-12-01';
    c.toggleReporteSeleccionado(10);

    c.programarMantenimiento();

    expect(confirmacion.confirmar).toHaveBeenCalledWith(jasmine.objectContaining({ titulo: 'Programar mantenimiento', textoConfirmar: 'Programar' }));
    expect(confirmacion.confirmar.calls.mostRecent().args[0].mensaje).toContain('01/12/2026');
    expect(mant.programar).toHaveBeenCalledWith(jasmine.objectContaining({ areaVerdeId: 1, reporteIds: [10] }));
    expect(notif.seguir).toHaveBeenCalledWith(jasmine.objectContaining({ exito: 'Mantenimiento programado para Plaza Norte' }));
    expect(c.guardandoMant).toBeFalse();
    expect(c.mantenimientoAreaId).toBeNull();
    expect(c.reportesSeleccionados.size).toBe(0);
  });

  it('si se cancela la confirmación no programa nada', async () => {
    await crear(false);
    c.mantenimientoAreaId = 1;
    c.mantenimientoFecha = '2026-12-01';
    c.toggleReporteSeleccionado(10);
    c.programarMantenimiento();
    expect(mant.programar).not.toHaveBeenCalled();
    expect(c.reportesSeleccionados.size).toBe(1);
  });

  it('deshabilitar un área es una acción peligrosa que se confirma y avisa el éxito', async () => {
    await crear();
    areas.deshabilitar.and.returnValue(of({ ...area, estado: 'INACTIVA' }));
    c.deshabilitarArea(area);
    expect(confirmacion.confirmar).toHaveBeenCalledWith(jasmine.objectContaining({ peligro: true, textoConfirmar: 'Deshabilitar' }));
    expect(areas.deshabilitar).toHaveBeenCalledWith(1);
    expect(notif.seguir).toHaveBeenCalledWith(jasmine.objectContaining({ exito: 'Plaza Norte deshabilitada' }));
    expect(c.areasEnCurso.size).toBe(0);
  });

  it('habilitar no pide confirmación', async () => {
    await crear();
    areas.habilitar.and.returnValue(of(area));
    c.habilitarArea({ ...area, estado: 'INACTIVA' });
    expect(confirmacion.confirmar).not.toHaveBeenCalled();
    expect(notif.seguir).toHaveBeenCalledWith(jasmine.objectContaining({ exito: 'Plaza Norte habilitada' }));
  });

  it('completar un mantenimiento se confirma como irreversible', async () => {
    await crear();
    mant.actualizarEstado.and.returnValue(of({ ...mantenimiento, estado: 'COMPLETADO' }));
    c.completarMantenimiento(mantenimiento);
    expect(confirmacion.confirmar).toHaveBeenCalledWith(jasmine.objectContaining({ peligro: true, titulo: 'Completar mantenimiento #5' }));
    expect(mant.actualizarEstado).toHaveBeenCalledWith(5, 'COMPLETADO');
    expect(c.mantEnCurso.size).toBe(0);
  });

  it('el formulario de área muestra el error junto al campo y bloquea el envío', async () => {
    await crear();
    const input = el().querySelector<HTMLInputElement>('#area-nombre')!;
    input.value = '   ';
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
    // (sin whenStable: el auto-refresco del panel de mensajería mantiene un timer vivo)
    fixture.detectChanges();
    fixture.detectChanges();

    expect(el().querySelector('#err-nombre')?.textContent).toContain('Ingresa el nombre del área');
    expect(input.getAttribute('aria-invalid')).toBe('true');
    expect(input.getAttribute('aria-describedby')).toBe('err-nombre');
    const crearBtn = Array.from(el().querySelectorAll<HTMLButtonElement>('button[type=submit]')).find(b => b.textContent?.includes('Crear'))!;
    expect(crearBtn.disabled).toBeTrue();
  });

  it('crear un área sigue la petición con un toast y evita el doble envío', async () => {
    await crear();
    areas.crear.and.returnValue(of(area));
    c.nuevaAreaNombre = ' Plaza Sur ';
    c.nuevaAreaUbicacion = 'Calle 2';
    c.crearAreaVerde();
    expect(areas.crear).toHaveBeenCalledWith(jasmine.objectContaining({ nombre: 'Plaza Sur', ubicacion: 'Calle 2' }));
    expect(notif.seguir).toHaveBeenCalledWith(jasmine.objectContaining({ exito: "Área 'Plaza Sur' creada" }));
    expect(c.creandoArea).toBeFalse();
    expect(c.nuevaAreaNombre).toBe('');
  });

  it('si falla la carga de áreas muestra "No se pudieron cargar" y ofrece reintentar', async () => {
    await crear();
    areas.listar.and.returnValue(throwError(() => ({ status: 503 })));
    c.areasVerdes = [];
    c.cargarAreasVerdes();
    fixture.detectChanges();

    expect(c.errorCargaAreas).toBeTrue();
    expect(el().textContent).toContain('No se pudieron cargar las áreas');
    expect(el().textContent).not.toContain('Aún no hay áreas verdes');
    // El aviso en línea ya tiene su "Reintentar": no se duplica en un toast.
    expect(notif.error).not.toHaveBeenCalled();
  });

  it('si falla una recarga con datos en pantalla avisa con un toast de id fijo que se cierra al recuperarse', async () => {
    await crear();
    areas.listar.and.returnValue(throwError(() => ({ status: 503 })));
    c.cargarAreasVerdes();
    c.cargarAreasVerdes();
    expect(notif.error).toHaveBeenCalledTimes(2);
    const [titulo, detalle, opciones] = notif.error.calls.mostRecent().args;
    expect(titulo).toBe('No se pudieron actualizar las áreas verdes');
    expect(detalle).toContain('ms-areas no está disponible');
    expect(detalle).not.toContain('Kafka');
    expect(opciones?.id).toBe('admin-carga-areas');
    expect(opciones?.accion?.etiqueta).toBe('Reintentar');
    expect(c.areasVerdes.length).toBe(1);

    areas.listar.and.returnValue(of([area]));
    opciones!.accion!.alHacer();
    expect(c.errorCargaAreas).toBeFalse();
    expect(notif.cerrar).toHaveBeenCalledWith('admin-carga-areas');
  });

  it('una carga nueva cancela la que está en curso (nunca dos en paralelo)', async () => {
    await crear();
    let activas = 0;
    areas.listar.and.callFake(() => new Observable<AreaVerde[]>(() => {
      activas++;
      return () => activas--;
    }));
    c.cargarAreasVerdes();
    c.cargarAreasVerdes();
    expect(activas).toBe(1);
    expect(c.cargandoAreas).toBeTrue();
  });
});
