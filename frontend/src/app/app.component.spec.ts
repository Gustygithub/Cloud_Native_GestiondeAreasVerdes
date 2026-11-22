import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { MsalBroadcastService, MsalService } from '@azure/msal-angular';
import { EventMessage, EventType } from '@azure/msal-browser';
import { NavigationError, Router, provideRouter } from '@angular/router';
import { Observable, of, Subject, throwError } from 'rxjs';
import { AppComponent } from './app.component';
import { NotificacionesService } from './shared/feedback';
import { crearNotificacionesFalso } from './shared/feedback/feedback.testing';

describe('AppComponent', () => {
  let notificaciones: jasmine.SpyObj<NotificacionesService>;
  let msalSubject$: Subject<EventMessage>;
  let redirect$: Observable<unknown>;
  let msalServiceStub: {
    handleRedirectObservable: () => Observable<unknown>;
    loginRedirect: jasmine.Spy;
    logoutRedirect: jasmine.Spy;
    instance: { getActiveAccount: () => null; getAllAccounts: () => unknown[]; setActiveAccount: jasmine.Spy };
  };

  beforeEach(async () => {
    try { sessionStorage.removeItem('aviso-sesion'); } catch { /* sin almacenamiento */ }
    notificaciones = crearNotificacionesFalso();
    msalSubject$ = new Subject<EventMessage>();
    redirect$ = of(null);
    msalServiceStub = {
      handleRedirectObservable: () => redirect$,
      loginRedirect: jasmine.createSpy('loginRedirect').and.returnValue(of(undefined)),
      logoutRedirect: jasmine.createSpy('logoutRedirect').and.returnValue(new Subject<void>()),
      instance: {
        getActiveAccount: () => null,
        getAllAccounts: () => [],
        setActiveAccount: jasmine.createSpy('setActiveAccount')
      }
    };
    const msalBroadcastServiceStub = {
      msalSubject$,
      inProgress$: new Subject()
    };

    await TestBed.configureTestingModule({
      imports: [AppComponent],
      providers: [
        provideRouter([]),
        { provide: MsalService, useValue: msalServiceStub },
        { provide: MsalBroadcastService, useValue: msalBroadcastServiceStub },
        { provide: NotificacionesService, useValue: notificaciones }
      ]
    }).compileComponents();
  });

  it('should create the app', () => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    expect(app).toBeTruthy();
  });

  it('alterna el menú lateral y lo cierra con Escape', fakeAsync(() => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    expect(app.menuAbierto).toBeFalse();
    app.alternarMenu();
    expect(app.menuAbierto).toBeTrue();
    tick();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    expect(app.menuAbierto).toBeFalse();
    tick();
  }));

  it('cerrarMenu deja el menú cerrado', fakeAsync(() => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    app.menuAbierto = true;
    app.cerrarMenu();
    expect(app.menuAbierto).toBeFalse();
    tick();
  }));

  it('gestiona el foco: entra al menú al abrir, vuelve al disparador al cerrar y vuelve inerte el contenido', fakeAsync(() => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    spyOn(app.auth, 'isLoggedIn').and.returnValue(true);
    document.body.appendChild(fixture.nativeElement);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const main = el.querySelector('.main')!;
    const hamburguesa = el.querySelector<HTMLElement>('.hamburguesa')!;
    // Forzamos visibilidad de los botones de móvil independientemente del viewport de Karma.
    hamburguesa.style.display = 'grid';
    el.querySelector<HTMLElement>('#menu-lateral .cerrar')!.style.display = 'grid';
    hamburguesa.focus();

    hamburguesa.click();
    fixture.detectChanges();
    tick();
    expect(main.hasAttribute('inert')).toBeTrue();
    expect(el.querySelector('#menu-lateral')!.contains(document.activeElement)).toBeTrue();

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    fixture.detectChanges();
    tick();
    expect(main.hasAttribute('inert')).toBeFalse();
    expect(document.activeElement).toBe(hamburguesa);
    el.remove();
  }));

  it('muestra la navegación con íconos SVG y sin emojis cuando hay sesión', () => {
    const fixture = TestBed.createComponent(AppComponent);
    const app = fixture.componentInstance;
    spyOn(app.auth, 'isLoggedIn').and.returnValue(true);
    fixture.detectChanges();
    const el: HTMLElement = fixture.nativeElement;
    const boton = el.querySelector('.hamburguesa')!;
    expect(boton.getAttribute('aria-controls')).toBe('menu-lateral');
    expect(boton.getAttribute('aria-expanded')).toBe('false');
    expect(el.querySelector('main#contenido')).toBeTruthy();
    expect(el.querySelector('.skip-link')).toBeTruthy();
    expect(el.querySelectorAll('.nav a app-icon').length).toBeGreaterThan(0);
    expect(/\p{Extended_Pictographic}/u.test(el.textContent ?? '')).toBeFalse();
  });

  describe('feedback de sesión', () => {
    const evento = (eventType: EventType, payload: unknown = null) =>
      ({ eventType, payload, interactionType: null, error: null, timestamp: 0 }) as unknown as EventMessage;

    it('si falla el redirect de MSAL avisa sin mostrar el detalle técnico y ofrece Reintentar', () => {
      redirect$ = throwError(() => new Error('AADSTS50011: detalle interno'));
      spyOn(console, 'error');
      const fixture = TestBed.createComponent(AppComponent);
      fixture.detectChanges();
      const [titulo, detalle, opciones] = notificaciones.error.calls.mostRecent().args;
      expect(titulo).toBe('No pudimos iniciar tu sesión');
      expect(detalle).not.toContain('AADSTS');
      opciones!.accion!.alHacer();
      expect(msalServiceStub.loginRedirect).toHaveBeenCalled();
    });

    it('LOGIN_SUCCESS confirma la sesión, orienta si no hay roles y navega a /reportes', () => {
      const fixture = TestBed.createComponent(AppComponent);
      const router = TestBed.inject(Router);
      spyOn(router, 'navigateByUrl').and.returnValue(Promise.resolve(true));
      spyOnProperty(fixture.componentInstance.auth, 'displayName').and.returnValue('Ana');
      fixture.detectChanges();
      msalSubject$.next(evento(EventType.LOGIN_SUCCESS, { account: { name: 'Ana' } }));
      expect(notificaciones.exito).toHaveBeenCalledWith('Sesión iniciada', 'Hola, Ana', jasmine.objectContaining({ id: 'sesion-iniciada' }));
      expect(notificaciones.info).toHaveBeenCalledWith('Entraste como ciudadano', jasmine.any(String), jasmine.any(Object));
      expect(router.navigateByUrl).toHaveBeenCalledWith('/reportes');
    });

    it('LOGIN_SUCCESS vuelve a la ruta pedida antes del login (state) si es interna', () => {
      const fixture = TestBed.createComponent(AppComponent);
      const router = TestBed.inject(Router);
      spyOn(router, 'navigateByUrl').and.returnValue(Promise.resolve(true));
      fixture.detectChanges();
      msalSubject$.next(evento(EventType.LOGIN_SUCCESS, { account: {}, state: '/admin/kafka' }));
      expect(router.navigateByUrl).toHaveBeenCalledWith('/admin/kafka');
      msalSubject$.next(evento(EventType.LOGIN_SUCCESS, { account: {}, state: '//malicioso.example' }));
      expect(router.navigateByUrl).toHaveBeenCalledWith('/reportes');
    });

    it('LOGIN_FAILURE muestra error con Reintentar y ACQUIRE_TOKEN_FAILURE avisa que la sesión expiró', () => {
      const fixture = TestBed.createComponent(AppComponent);
      fixture.detectChanges();
      msalSubject$.next(evento(EventType.LOGIN_FAILURE));
      expect(notificaciones.error).toHaveBeenCalledWith('No pudimos iniciar tu sesión', 'Inténtalo de nuevo.', jasmine.any(Object));
      msalSubject$.next(evento(EventType.ACQUIRE_TOKEN_FAILURE));
      const opciones = notificaciones.advertencia.calls.mostRecent().args[2]!;
      expect(notificaciones.advertencia.calls.mostRecent().args[0]).toBe('Tu sesión expiró');
      expect(opciones.accion!.etiqueta).toBe('Iniciar sesión');
    });

    it('si la navegación posterior al login falla ofrece recargar', fakeAsync(() => {
      const fixture = TestBed.createComponent(AppComponent);
      const router = TestBed.inject(Router);
      spyOn(router, 'navigateByUrl').and.returnValue(Promise.reject(new Error('chunk')));
      fixture.detectChanges();
      msalSubject$.next(evento(EventType.LOGIN_SUCCESS, { account: {} }));
      tick();
      expect(notificaciones.error).toHaveBeenCalledWith('No pudimos cargar la sección', jasmine.any(String),
        jasmine.objectContaining({ accion: jasmine.objectContaining({ etiqueta: 'Recargar' }) }));
    }));

    it('un NavigationError global (chunk perezoso) también se avisa', () => {
      spyOn(console, 'error');
      const fixture = TestBed.createComponent(AppComponent);
      fixture.detectChanges();
      (TestBed.inject(Router).events as Subject<unknown>).next(new NavigationError(1, '/admin/kafka', new Error('x')));
      expect(notificaciones.error).toHaveBeenCalledWith('No pudimos cargar la sección', jasmine.any(String), jasmine.any(Object));
    });

    it('Cerrar sesión se bloquea con "Cerrando sesión…" y aria-busy mientras redirige', () => {
      const fixture = TestBed.createComponent(AppComponent);
      const app = fixture.componentInstance;
      spyOn(app.auth, 'isLoggedIn').and.returnValue(true);
      fixture.detectChanges();
      const boton: HTMLButtonElement = fixture.nativeElement.querySelector('.salir');
      boton.click();
      boton.click();
      fixture.detectChanges();
      expect(msalServiceStub.logoutRedirect).toHaveBeenCalledTimes(1);
      expect(boton.disabled).toBeTrue();
      expect(boton.getAttribute('aria-busy')).toBe('true');
      expect(boton.textContent).toContain('Cerrando sesión…');
    });

    it('si el logout falla reactiva el botón y lo explica', () => {
      msalServiceStub.logoutRedirect.and.returnValue(throwError(() => ({ errorCode: 'x' })));
      spyOn(console, 'error');
      const app = TestBed.createComponent(AppComponent).componentInstance;
      app.logout();
      expect(app.saliendo()).toBeFalse();
      expect(notificaciones.error).toHaveBeenCalledWith('No pudimos cerrar tu sesión', jasmine.any(String));
    });

    it('si la página vuelve de la bfcache tras el redirect, reactiva "Cerrar sesión"', () => {
      const app = TestBed.createComponent(AppComponent).componentInstance;
      app.saliendo.set(true);
      window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: false }));
      expect(app.saliendo()).toBeTrue();
      window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true }));
      expect(app.saliendo()).toBeFalse();
    });

    it('al volver del logout muestra "Cerraste sesión" una sola vez', () => {
      sessionStorage.setItem('aviso-sesion', 'logout');
      TestBed.createComponent(AppComponent).detectChanges();
      expect(notificaciones.info).toHaveBeenCalledWith('Cerraste sesión', 'Hasta pronto.');
      expect(sessionStorage.getItem('aviso-sesion')).toBeNull();
    });

    it('muestra "Ciudadano" en vez de "sin rol" cuando la cuenta no tiene App Roles', () => {
      const fixture = TestBed.createComponent(AppComponent);
      spyOn(fixture.componentInstance.auth, 'isLoggedIn').and.returnValue(true);
      fixture.detectChanges();
      const texto = fixture.nativeElement.querySelector('.user-info small').textContent;
      expect(texto).toContain('Ciudadano');
      expect(texto).not.toContain('sin rol');
    });
  });
});
