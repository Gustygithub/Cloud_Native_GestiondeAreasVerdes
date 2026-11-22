// Las piezas que usa la carga inicial (AppComponent, HomeComponent, guards) importan
// notificaciones.service / toaster-accesible.directive directamente: este barril también
// expone ConfirmacionService, que trae el Dialog/Overlay de la CDK y debe quedar en las rutas diferidas.
export { NotificacionesService, TOAST } from './notificaciones.service';
export type { MotorToast, IdNotificacion, OpcionesNotificacion, MensajesSeguimiento } from './notificaciones.service';
export { ConfirmacionService } from './confirmacion.service';
export { ConfirmacionDialogComponent } from './confirmacion-dialog.component';
export type { OpcionesConfirmacion, DatosConfirmacion } from './confirmacion-dialog.component';
export { ToasterAccesibleDirective } from './toaster-accesible.directive';
// Traducción de HttpErrorResponse a español: se reutiliza la de core (no se duplica).
export { mensajeErrorBackend } from '../../core/services/mensaje-error';
