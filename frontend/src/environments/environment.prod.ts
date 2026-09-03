// Configuración de producción. Estos valores se inyectan en build time
// (por ejemplo generando este archivo desde variables de entorno en el pipeline
// de CI/CD, o con file replacement de Angular) — nunca se hardcodean credenciales
// secretas porque una SPA no las necesita (PKCE), solo IDs públicos.
export const environment = {
  production: true,
  demo: false,

  // Microservicios de producción.
  // Reemplazar estos valores durante el despliegue/CI-CD.
  areasApiBaseUrl: 'https://CHANGE_ME-areas.example.com/api',
  reportesApiBaseUrl: 'https://CHANGE_ME-reportes.example.com/api',

  azureAd: {
    clientId: 'CHANGE_ME-spa-client-id',
    tenantId: 'CHANGE_ME-tenant-id',
    redirectUri: 'https://CHANGE_ME.example.com',
    postLogoutRedirectUri: 'https://CHANGE_ME.example.com',
    apiScope: 'api://CHANGE_ME-api-client-id/AreasVerdes.ReadWrite'
  }
};
