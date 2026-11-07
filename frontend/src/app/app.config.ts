import { APP_INITIALIZER, ApplicationConfig, provideZoneChangeDetection } from '@angular/core';
import { provideRouter, withViewTransitions } from '@angular/router';
import { HTTP_INTERCEPTORS, provideHttpClient, withFetch, withInterceptorsFromDi } from '@angular/common/http';
import {
  MSAL_GUARD_CONFIG,
  MSAL_INSTANCE,
  MSAL_INTERCEPTOR_CONFIG,
  MsalBroadcastService,
  MsalGuard,
  MsalInterceptor,
  MsalService
} from '@azure/msal-angular';
import { IPublicClientApplication } from '@azure/msal-browser';

import { routes } from './app.routes';
import { MSALGuardConfigFactory, MSALInstanceFactory, MSALInterceptorConfigFactory } from './core/auth-config';

/**
 * Arranque de MSAL en bootstrap standalone. Tres responsabilidades, en este orden:
 *
 * 1. initialize(): msal-browser v3 lo exige antes de cualquier otra operación.
 * 2. handleRedirectPromise(): procesa el "#code=..." que Azure devuelve al volver
 *    del login, lo canjea por tokens y guarda la cuenta en caché. Sin esto la
 *    sesión se pierde silenciosamente en cada redirect (getAllAccounts() = []).
 *    En el patrón NgModule lo hacía MsalRedirectComponent; acá va a mano.
 * 3. setActiveAccount(): deja la cuenta como activa, que es lo que leen
 *    AuthService.account y el MsalInterceptor al pedir tokens.
 *
 * El APP_INITIALIZER espera esta promesa, así que ningún guard corre antes de
 * que la sesión esté resuelta.
 */
export function initializeMsal(instance: IPublicClientApplication) {
  return async () => {
    await instance.initialize();

    const result = await instance.handleRedirectPromise();

    if (result?.account) {
      // Venimos de un login recién completado.
      instance.setActiveAccount(result.account);
    } else if (!instance.getActiveAccount() && instance.getAllAccounts().length > 0) {
      // Recarga normal: ya había sesión en caché, solo falta marcarla activa.
      instance.setActiveAccount(instance.getAllAccounts()[0]);
    }
  };
}

export const appConfig: ApplicationConfig = {
  providers: [
    provideZoneChangeDetection({ eventCoalescing: true }),
    // Transición entre rutas con la View Transitions API nativa (estilos en styles.scss).
    // Los navegadores sin soporte simplemente cambian de vista sin animar.
    provideRouter(routes, withViewTransitions({ skipInitialTransition: true })),
    // withFetch(): el backend fetch entrega el cuerpo por partes (partialText), lo que
    // permite leer el stream SSE de ms-metricas con HttpClient y el MsalInterceptor.
    provideHttpClient(withFetch(), withInterceptorsFromDi()),
    {
      provide: HTTP_INTERCEPTORS,
      useClass: MsalInterceptor,
      multi: true
    },
    {
      provide: MSAL_INSTANCE,
      useFactory: MSALInstanceFactory
    },
    {
      provide: MSAL_GUARD_CONFIG,
      useFactory: MSALGuardConfigFactory
    },
    {
      provide: MSAL_INTERCEPTOR_CONFIG,
      useFactory: MSALInterceptorConfigFactory
    },
    MsalService,
    MsalGuard,
    MsalBroadcastService,
    {
      provide: APP_INITIALIZER,
      useFactory: initializeMsal,
      deps: [MSAL_INSTANCE],
      multi: true
    }
  ]
};