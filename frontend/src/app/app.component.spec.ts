import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { MsalBroadcastService, MsalService } from '@azure/msal-angular';
import { provideRouter } from '@angular/router';
import { of, Subject } from 'rxjs';
import { AppComponent } from './app.component';

describe('AppComponent', () => {
  beforeEach(async () => {
    const msalServiceStub = {
      handleRedirectObservable: () => of(null),
      instance: {
        getActiveAccount: () => null,
        getAllAccounts: () => [],
        setActiveAccount: () => undefined
      }
    };
    const msalBroadcastServiceStub = {
      msalSubject$: new Subject(),
      inProgress$: new Subject()
    };

    await TestBed.configureTestingModule({
      imports: [AppComponent],
      providers: [
        provideRouter([]),
        { provide: MsalService, useValue: msalServiceStub },
        { provide: MsalBroadcastService, useValue: msalBroadcastServiceStub }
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
});
