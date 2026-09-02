// Configuración de desarrollo. NINGÚN secreto va acá: el Client ID y el Tenant ID
// de una SPA registrada en Azure AD son identificadores públicos (la app usa PKCE,
// no client secret). Aun así, se sacan a este archivo (no hardcodeados en el código)
// para poder cambiarlos por ambiente sin tocar componentes/servicios.
export const environment = {
  production: false,
  // MODO DEMO: login local simulado + datos de ejemplo en memoria, para probar toda
  // la app sin Azure ni backend. Poner en false para usar el login real (MSAL/Azure).
  demo: true,
  apiBaseUrl: 'http://localhost:8080/api',
  azureAd: {
    clientId: 'CHANGE_ME-spa-client-id',
    tenantId: 'CHANGE_ME-tenant-id',
    redirectUri: 'http://localhost:4200',
    postLogoutRedirectUri: 'http://localhost:4200',
    // Scope expuesto por la API (App Registration del backend). Formato:
    // api://<api-client-id>/<scope-name>
    apiScope: 'api://CHANGE_ME-api-client-id/AreasVerdes.ReadWrite'
  }
};
