import { ComponentFixture, TestBed } from '@angular/core/testing';
import { MsalService } from '@azure/msal-angular';

import { HomeComponent } from './home.component';

describe('HomeComponent', () => {
  let component: HomeComponent;
  let fixture: ComponentFixture<HomeComponent>;

  beforeEach(async () => {
    const msalServiceStub = {
      instance: {
        getActiveAccount: () => null,
        getAllAccounts: () => [],
        loginRedirect: () => undefined,
        logoutRedirect: () => undefined
      },
      loginRedirect: () => undefined,
      logoutRedirect: () => undefined
    };

    await TestBed.configureTestingModule({
      imports: [HomeComponent],
      providers: [{ provide: MsalService, useValue: msalServiceStub }]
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
});
