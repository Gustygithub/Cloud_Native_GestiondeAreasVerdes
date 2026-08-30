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
});
