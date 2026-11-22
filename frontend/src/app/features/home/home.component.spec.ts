import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MsalService } from '@azure/msal-angular';
import { Router, provideRouter } from '@angular/router';
import { Subject, throwError } from 'rxjs';
import { NotificacionesService } from '../../shared/feedback';
import { crearNotificacionesFalso } from '../../shared/feedback/feedback.testing';

import { HomeComponent } from './home.component';

describe('HomeComponent', () => {
  let component: HomeComponent;
  let fixture: ComponentFixture<HomeComponent>;
  let notificaciones: jasmine.SpyObj<NotificacionesService>;
  let loginRedirect: jasmine.Spy;

  beforeEach(async () => {
    notificaciones = crearNotificacionesFalso();
    // Observable que no completa: simula el redirect a Microsoft en curso.
    loginRedirect = jasmine.createSpy('loginRedirect').and.returnValue(new Subject<void>());
    const msalServiceStub = {
      instance: {
        getActiveAccount: () => null,
        getAllAccounts: () => [],
        loginRedirect: () => undefined,
        logoutRedirect: () => undefined
      },
      loginRedirect,
      logoutRedirect: () => undefined
    };

    await TestBed.configureTestingModule({
      imports: [HomeComponent],
      providers: [
        provideRouter([]),
        { provide: MsalService, useValue: msalServiceStub },
        { provide: NotificacionesService, useValue: notificaciones }
      ]
    })
    .compileComponents();

    fixture = TestBed.createComponent(HomeComponent);
    component = fixture.componentInstance;
    fixture.detectChanges();
  });

  it('should create', () => {
    expect(component).toBeTruthy();
  });

  it('muestra la landing con logo, titular y "Cómo funciona" sin sesión', () => {
    const el: HTMLElement = fixture.nativeElement;
    expect(el.querySelector('app-logo')).toBeTruthy();
    expect(el.querySelector('h1')?.textContent).toContain('Cuida tus plazas y parques');
    expect(el.querySelectorAll('#como-funciona li').length).toBe(3);
  });

  it('las cifras van antes de su etiqueta en el DOM y no hay estilos inline', () => {
    const el: HTMLElement = fixture.nativeElement;
    const items = el.querySelectorAll('.stats li');
    expect(items.length).toBe(3);
    items.forEach(li => expect(li.firstElementChild?.tagName).toBe('STRONG'));
    expect(el.querySelector('[style]')).toBeNull();
  });

  it('no usa emojis como íconos', () => {
    const texto = (fixture.nativeElement as HTMLElement).textContent ?? '';
    expect(/\p{Extended_Pictographic}/u.test(texto)).toBeFalse();
  });

  describe('inicio de sesión (modo real)', () => {
    const botones = () => Array.from(
      (fixture.nativeElement as HTMLElement).querySelectorAll<HTMLButtonElement>('button[aria-busy], .top button, .actions button'));

    it('bloquea los dos botones con "Redirigiendo a Microsoft…" y evita el doble envío', () => {
      const comenzar = (fixture.nativeElement as HTMLElement).querySelector<HTMLButtonElement>('.actions .btn-lime')!;
      comenzar.click();
      comenzar.click();
      fixture.detectChanges();
      expect(loginRedirect).toHaveBeenCalledTimes(1);
      const lista = botones();
      expect(lista.length).toBe(2);
      lista.forEach((b) => {
        expect(b.disabled).toBeTrue();
        expect(b.getAttribute('aria-busy')).toBe('true');
        expect(b.textContent).toContain('Redirigiendo a Microsoft…');
      });
    });

    it('pasa la ruta "volver" que dejó el guard a MSAL como state', async () => {
      await TestBed.inject(Router).navigateByUrl('/?volver=%2Freportes');
      component.login();
      expect(loginRedirect).toHaveBeenCalledWith(jasmine.objectContaining({ state: '/reportes' }));
    });

    it('si MSAL falla reactiva los botones y muestra un error comprensible', () => {
      spyOn(console, 'error');
      loginRedirect.and.returnValue(throwError(() => new Error('config inválida')));
      component.login();
      fixture.detectChanges();
      expect(component.iniciando()).toBeFalse();
      expect(notificaciones.error).toHaveBeenCalledWith('No pudimos abrir el inicio de sesión', 'Recarga la página e inténtalo de nuevo.');
      botones().forEach((b) => expect(b.disabled).toBeFalse());
    });

    it('interaction_in_progress se informa como espera, no como error', () => {
      loginRedirect.and.returnValue(throwError(() => ({ errorCode: 'interaction_in_progress' })));
      component.login();
      expect(notificaciones.info).toHaveBeenCalledWith('Ya estamos abriendo el inicio de sesión', 'Espera un momento…');
      expect(notificaciones.error).not.toHaveBeenCalled();
    });
  });

  describe('inicio de sesión demo', () => {
    it('si el almacenamiento está bloqueado no recarga y lo explica', () => {
      spyOn(component.auth, 'loginDemo').and.returnValue(false);
      component.loginDemo('Admin');
      expect(component.iniciando()).toBeFalse();
      expect(component.rolEntrando()).toBeNull();
      expect(notificaciones.error).toHaveBeenCalledWith('No pudimos iniciar la sesión demo', jasmine.stringContaining('almacenamiento'));
    });

    it('marca el rol pulsado como "Entrando…" e ignora más clics', () => {
      const spy = spyOn(component.auth, 'loginDemo').and.returnValue(true);
      component.loginDemo('Ciudadano');
      component.loginDemo('Admin');
      expect(spy).toHaveBeenCalledTimes(1);
      expect(component.rolEntrando()).toBe('Ciudadano');
      expect(component.iniciando()).toBeTrue();
    });

    it('al volver con "Atrás" (página restaurada de la bfcache) reactiva los botones', () => {
      spyOn(component.auth, 'loginDemo').and.returnValue(true);
      component.loginDemo('Admin');
      window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true }));
      expect(component.iniciando()).toBeFalse();
      expect(component.rolEntrando()).toBeNull();
    });
  });
});
