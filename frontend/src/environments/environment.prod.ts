// Configuración de producción (despliegue en Azure: una VM con Caddy como reverse proxy).
// Caddy sirve el frontend y los microservicios en el MISMO origen (https://DOMINIO),
// así que no hay URLs que reemplazar al desplegar: todo se arma con
// window.location.origin y el mismo build funciona en cualquier dominio.
//
// OJO, "mismo origen" no exime al backend de CORS: el navegador igual envía
// Origin: https://DOMINIO en POST/PATCH/DELETE. Para que Spring lo reconozca como
// propio, los 5 microservicios deben correr con SERVER_FORWARD_HEADERS_STRATEGY=framework
// (Caddy manda X-Forwarded-Proto/Host) y ms-metricas, ms-kafka-admin y ms-rabbit-admin
// además con CORS_ALLOWED_ORIGINS=https://DOMINIO. Sin eso las GET andan y las
// escrituras caen con 403 "Invalid CORS request".
//
// Ruteo de Caddy (handle_path quita el prefijo /svc/<servicio> antes de reenviar,
// así a cada controller le llega /api/...; estos bloques van antes del fallback de la SPA):
//   /svc/reportes/*     -> ms-reportes:8081
//   /svc/areas/*        -> ms-areas:8082
//   /svc/metricas/*     -> ms-metricas:8084 (SSE: flush_interval -1 y sin encode)
//   /svc/kafka-admin/*  -> ms-kafka-admin:8085
// ms-rabbit-admin (8083) no se publica en Caddy: el frontend no lo consume y es una
// API de administración; se usa solo por túnel SSH.
//
// NINGÚN secreto va acá: Client ID, Tenant ID y scope son identificadores públicos (PKCE).
const origen = window.location.origin;

export const environment = {
  production: true,

  // En producción siempre login real contra Entra: nunca el login simulado.
  demo: false,

  // Microservicios, mismo origen bajo /svc/<servicio>/api.
  // Son URLs absolutas (con el origen actual) para que el MsalInterceptor compare
  // protocolo + host + ruta y adjunte el Bearer a todas las llamadas de cada servicio.
  areasApiBaseUrl: `${origen}/svc/areas/api`,
  reportesApiBaseUrl: `${origen}/svc/reportes/api`,
  metricasApiBaseUrl: `${origen}/svc/metricas/api/metricas`,
  kafkaAdminApiBaseUrl: `${origen}/svc/kafka-admin/api/kafka`,

  azureAd: {
    clientId: '6200423c-0411-4fa5-9c11-cdf38959e059',
    tenantId: '5e8879be-9f66-466a-8706-2a4acaa1d3b4',

    // Este tenant es Microsoft Entra External ID (CIAM), no workforce.
    // Sus cuentas locales SOLO pueden autenticarse en ciamlogin.com;
    // login.microsoftonline.com devuelve AADSTS500208 para ellas.
    ciamDomain: 'cristiancloudnative.ciamlogin.com',

    // El origen donde se sirve la SPA (https://<label>.<region>.cloudapp.azure.com),
    // sin barra final. Ese valor EXACTO debe agregarse como redirect URI en
    // Authentication > Single-page application del App Registration del frontend
    // (hoy solo tiene http://localhost:4200); si no, el login falla con AADSTS50011.
    // Entrar por la IP u otro hostname cambia el origen y rompe el login: usar solo DOMINIO.
    redirectUri: origen,
    postLogoutRedirectUri: origen,

    // Scope expuesto por la API (App Registration del backend).
    apiScope: 'api://40ef3baa-b1f3-4edb-873f-2e39d821fa62/access_as_user'
  }
};
