// Configuración de desarrollo. NINGÚN secreto va acá: el Client ID y el Tenant ID
// de una SPA registrada en Azure AD son identificadores públicos (la app usa PKCE,
// no client secret). Aun así, se sacan a este archivo para poder cambiarlos
// por ambiente sin tocar componentes/servicios.
export const environment = {
  production: false,

  // MODO DEMO: login local simulado + datos de ejemplo en memoria.
  // false = login real con Microsoft Entra ID + backend.
  demo: false,

  // Microservicios locales
  areasApiBaseUrl: 'http://localhost:8082/api',
  reportesApiBaseUrl: 'http://localhost:8081/api',

  // Streaming con Apache Kafka (complementa RabbitMQ, no lo reemplaza)
  // ms-metricas: métricas en tiempo real (SSE) y simulador de carga.
  metricasApiBaseUrl: 'http://localhost:8084/api/metricas',
  // ms-kafka-admin: administración del clúster (tópicos y consumer groups).
  kafkaAdminApiBaseUrl: 'http://localhost:8085/api/kafka',

  azureAd: {
    clientId: '6200423c-0411-4fa5-9c11-cdf38959e059',
    tenantId: '5e8879be-9f66-466a-8706-2a4acaa1d3b4',

    // Este tenant es Microsoft Entra External ID (CIAM), no workforce.
    // Sus cuentas locales SOLO pueden autenticarse en ciamlogin.com;
    // login.microsoftonline.com devuelve AADSTS500208 para ellas.
    ciamDomain: 'cristiancloudnative.ciamlogin.com',

    redirectUri: 'http://localhost:4200',
    postLogoutRedirectUri: 'http://localhost:4200',

    // Scope expuesto por la API (App Registration del backend).
    apiScope: 'api://40ef3baa-b1f3-4edb-873f-2e39d821fa62/access_as_user'
  }
};