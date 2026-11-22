import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideHttpClient } from '@angular/common/http';
import { provideHttpClientTesting } from '@angular/common/http/testing';
import { provideRouter } from '@angular/router';
import { MsalService } from '@azure/msal-angular';

import { AdminComponent } from './admin.component';

describe('AdminComponent', () => {
  let component: AdminComponent;
  let fixture: ComponentFixture<AdminComponent>;

  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AdminComponent],
      providers: [
        provideHttpClient(), provideHttpClientTesting(), provideRouter([]),
        // AreaVerdeService -> AuthService -> MsalService: basta un stub sin cuentas.
        { provide: MsalService, useValue: { instance: { getActiveAccount: () => null, getAllAccounts: () => [] } } }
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
