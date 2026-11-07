import { Routes } from '@angular/router';
import { HomeComponent } from './features/home/home.component';
import { ReportesComponent } from './features/reportes/reportes.component';
import { AdminComponent } from './features/admin/admin.component';
import { adminGuard } from './core/guards/admin.guard';
import { sessionGuard } from './core/guards/session.guard';

export const routes: Routes = [
  { path: '', component: HomeComponent },
  { path: 'reportes', component: ReportesComponent, canActivate: [sessionGuard] },
  { path: 'admin', component: AdminComponent, canActivate: [sessionGuard, adminGuard] },
  // Streaming con Kafka: carga diferida para no engordar el bundle inicial.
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
