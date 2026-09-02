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
  { path: '**', redirectTo: '' }
];
