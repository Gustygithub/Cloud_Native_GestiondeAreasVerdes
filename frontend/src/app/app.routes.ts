import { Routes } from '@angular/router';
import { HomeComponent } from './features/home/home.component';
import { adminGuard } from './core/guards/admin.guard';
import { sessionGuard } from './core/guards/session.guard';

export const routes: Routes = [
  { path: '', component: HomeComponent },
  // Todo lo que exige sesión se carga en diferido: así el bundle inicial (landing + login) no
  // arrastra formularios ni el Dialog/Overlay de la CDK que usan las confirmaciones.
  {
    path: 'reportes',
    canActivate: [sessionGuard],
    loadComponent: () => import('./features/reportes/reportes.component').then(m => m.ReportesComponent)
  },
  {
    path: 'admin',
    canActivate: [sessionGuard, adminGuard],
    loadComponent: () => import('./features/admin/admin.component').then(m => m.AdminComponent)
  },
  {
    path: 'admin/metricas',
    canActivate: [sessionGuard, adminGuard],
    loadComponent: () => import('./features/admin/metricas-tiempo-real/metricas-tiempo-real.component')
      .then(m => m.MetricasTiempoRealComponent)
  },
  {
    path: 'admin/kafka',
    canActivate: [sessionGuard, adminGuard],
    loadComponent: () => import('./features/admin/kafka-panel/kafka-panel.component').then(m => m.KafkaPanelComponent)
  },
  { path: '**', redirectTo: '' }
];
