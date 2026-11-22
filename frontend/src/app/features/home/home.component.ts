import { Component } from '@angular/core';
import { RouterLink } from '@angular/router';
import { AuthService } from '../../core/services/auth.service';
import { environment } from '../../../environments/environment';
import { IconComponent } from '../../shared/icon/icon.component';
import { LogoComponent } from '../../shared/logo/logo.component';
import { RevealDirective } from '../../shared/motion';

@Component({
  selector: 'app-home',
  standalone: true,
  imports: [RouterLink, IconComponent, LogoComponent, RevealDirective],
  templateUrl: './home.component.html',
  styleUrl: './home.component.scss'
})
export class HomeComponent {
  readonly demo = environment.demo === true;

  constructor(public auth: AuthService) {}

  login(): void {
    this.auth.login();
  }

  loginDemo(rol: 'Admin' | 'Ciudadano'): void {
    this.auth.loginDemo(rol);
  }

  logout(): void {
    this.auth.logout();
  }
}
