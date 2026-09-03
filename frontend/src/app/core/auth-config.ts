import { LogLevel, PublicClientApplication, InteractionType, BrowserCacheLocation } from '@azure/msal-browser';
import {
  MsalGuardConfiguration,
  MsalInterceptorConfiguration
} from '@azure/msal-angular';
import { environment } from '../../environments/environment';

/**
 * Instancia de MSAL para Azure AD (Microsoft Entra ID).
 * authority: v2 endpoint del tenant específico -> Spring Boot valida ese mismo issuer.
 */
export function MSALInstanceFactory(): PublicClientApplication {
  return new PublicClientApplication({
    auth: {
      clientId: environment.azureAd.clientId,
      authority: `https://login.microsoftonline.com/${environment.azureAd.tenantId}`,
      redirectUri: environment.azureAd.redirectUri,
      postLogoutRedirectUri: environment.azureAd.postLogoutRedirectUri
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

  return {
    interactionType: InteractionType.Redirect,
    protectedResourceMap
  };
}
