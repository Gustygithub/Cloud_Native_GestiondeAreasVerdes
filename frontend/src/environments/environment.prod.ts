// Configuración de producción. Estos valores se inyectan en build time
// (por ejemplo generando este archivo desde variables de entorno en el pipeline
// de CI/CD, o con file replacement de Angular) — nunca se hardcodean credenciales
// secretas porque una SPA no las necesita (PKCE), solo IDs públicos.
export const environment = {
  production: true,

  // En producción siempre login real contra Entra: nunca el login simulado.
  demo: false,

  // Microservicios de producción.
  // AJUSTAR AL DESPLEGAR: reemplazar por el endpoint público del API Gateway
  // (o por las URLs reales de cada microservicio) antes de hacer `npm run build`.
  areasApiBaseUrl: 'https://REEMPLAZAR-areas.example.com/api',
  reportesApiBaseUrl: 'https://REEMPLAZAR-reportes.example.com/api',
  metricasApiBaseUrl: 'https://REEMPLAZAR-metricas.example.com/api/metricas',
  kafkaAdminApiBaseUrl: 'https://REEMPLAZAR-kafka-admin.example.com/api/kafka',

  azureAd: {
    clientId: '6200423c-0411-4fa5-9c11-cdf38959e059',
    tenantId: '5e8879be-9f66-466a-8706-2a4acaa1d3b4',

    // Este tenant es Microsoft Entra External ID (CIAM), no workforce.
    // Sus cuentas locales SOLO pueden autenticarse en ciamlogin.com;
    // login.microsoftonline.com devuelve AADSTS500208 para ellas.
    ciamDomain: 'cristiancloudnative.ciamlogin.com',

    // AJUSTAR AL DESPLEGAR: dominio real del frontend. Ambos valores deben quedar
    // registrados como redirect URI (plataforma SPA) en el App Registration del frontend.
    redirectUri: 'https://REEMPLAZAR.example.com',
    postLogoutRedirectUri: 'https://REEMPLAZAR.example.com',

    // Scope expuesto por la API (App Registration del backend).
    apiScope: 'api://40ef3baa-b1f3-4edb-873f-2e39d821fa62/access_as_user'
  }
};
