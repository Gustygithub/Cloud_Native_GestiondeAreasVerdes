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
 * interactionType Redirect evita problemas de popup bloqueado en navegadores.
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
 * MsalInterceptor: adjunta automáticamente el access token como Bearer en cada
 * llamada HTTP cuya URL matchee una entrada de este mapa.
 */
export function MSALInterceptorConfigFactory(): MsalInterceptorConfiguration {
  const protectedResourceMap = new Map<string, Array<string>>();
  // MSAL hace match por prefijo: cualquier request cuya URL empiece con apiBaseUrl
  // recibe el Bearer token automáticamente.
  protectedResourceMap.set(environment.apiBaseUrl, [environment.azureAd.apiScope]);

  return {
    interactionType: InteractionType.Redirect,
    protectedResourceMap
  };
}
