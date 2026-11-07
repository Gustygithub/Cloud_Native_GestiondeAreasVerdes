import { LogLevel, PublicClientApplication, InteractionType, BrowserCacheLocation } from '@azure/msal-browser';
import {
  MsalGuardConfiguration,
  MsalInterceptorConfiguration
} from '@azure/msal-angular';

import { environment } from '../../environments/environment';

/**
 * Instancia de MSAL para Microsoft Entra External ID (CIAM).
 *
 * authority: apunta a ciamlogin.com, no a login.microsoftonline.com. Este tenant
 *   es de tipo External ID y sus cuentas locales no pueden autenticarse en el
 *   endpoint workforce (AADSTS500208).
 * knownAuthorities: obligatorio. MSAL solo confía en login.microsoftonline.com
 *   por defecto; sin declarar este dominio aquí, rechaza la petición antes de
 *   enviarla.
 *
 * El issuer resultante es https://<tenantId>.ciamlogin.com/<tenantId>/v2.0
 * (ojo: subdominio GUID, no el nombre del tenant) y Spring Boot debe validar
 * exactamente ese valor.
 */
export function MSALInstanceFactory(): PublicClientApplication {
  return new PublicClientApplication({
    auth: {
      clientId: environment.azureAd.clientId,
      authority: `https://${environment.azureAd.ciamDomain}/${environment.azureAd.tenantId}`,
      knownAuthorities: [environment.azureAd.ciamDomain],
      redirectUri: environment.azureAd.redirectUri,
      postLogoutRedirectUri: environment.azureAd.postLogoutRedirectUri,
      // Tras procesar la respuesta, MSAL vuelve a redirectUri en vez de restaurar la
      // URL previa al login. Así el "#code=..." del redirect no queda visible en la barra.
      navigateToLoginRequestUrl: false
    },
    cache: {
      cacheLocation: BrowserCacheLocation.LocalStorage,
      storeAuthStateInCookie: false
    },
    system: {
      loggerOptions: {
        loggerCallback: () => {},
        logLevel: LogLevel.Warning,
        piiLoggingEnabled: false
      }
    }
  });
}

/**
 * MsalGuard: protege rutas privadas exigiendo sesión iniciada.
 */
export function MSALGuardConfigFactory(): MsalGuardConfiguration {
  return {
    interactionType: InteractionType.Redirect,
    authRequest: {
      scopes: [environment.azureAd.apiScope]
    }
  };
}

/**
 * MsalInterceptor: adjunta automáticamente el access token como Bearer
 * en las llamadas HTTP dirigidas a cualquiera de los microservicios protegidos.
 */
export function MSALInterceptorConfigFactory(): MsalInterceptorConfiguration {
  const protectedResourceMap = new Map<string, Array<string>>();

  // ms-areas
  protectedResourceMap.set(
    environment.areasApiBaseUrl,
    [environment.azureAd.apiScope]
  );

  // ms-reportes
  protectedResourceMap.set(
    environment.reportesApiBaseUrl,
    [environment.azureAd.apiScope]
  );

  // ms-metricas (incluye el stream SSE: el Bearer viaja en el header, nunca en la URL)
  protectedResourceMap.set(
    environment.metricasApiBaseUrl,
    [environment.azureAd.apiScope]
  );

  // ms-kafka-admin
  protectedResourceMap.set(
    environment.kafkaAdminApiBaseUrl,
    [environment.azureAd.apiScope]
  );

  return {
    interactionType: InteractionType.Redirect,
    protectedResourceMap
  };
}
