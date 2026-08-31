# Pedidos360 — Gestión de Áreas Verdes Ciudadanas

Proyecto del Parcial I (DSY1107). Sistema de gestión de áreas verdes municipales
(plazas, parques, jardines) con arquitectura cloud-native: frontend Angular +
backend Spring Boot, autenticación vía Azure AD (Microsoft Entra ID) con MSAL, y
despliegue en AWS (EC2 + API Gateway + RDS). El nombre de carpeta/paquete
(`pedidos360` / `com.pedidos360`) se mantiene desde el scaffold inicial del
proyecto; el dominio de negocio es el de áreas verdes descrito abajo.

Este proyecto es independiente del resto del repo (FAENA): comparte solo el espacio
de trabajo, no el código ni el stack.

## Estructura

```
pedidos360/
  backend/    Spring Boot 3 + Spring Security OAuth2 Resource Server
  frontend/   Angular 19 + @azure/msal-angular
```

## Modelo de dominio

Un **Ciudadano** reporta un problema (**Reporte**) sobre un **AreaVerde** (plaza,
parque o jardín). El Admin revisa los reportes y programa un **Mantenimiento** para
un área, asociando uno o más reportes pendientes a ese mantenimiento.

- `AreaVerde`: nombre, ubicación, tipo (`PLAZA`/`PARQUE`/`JARDIN`), estado
  (`ACTIVA`/`EN_MANTENIMIENTO`).
- `Reporte`: ciudadano (FK), áreaVerde (FK), descripción, categoría (`BASURA`,
  `PODA`, `ILUMINACION`, `JUEGOS_DANADOS`, `OTRO`), estado (`PENDIENTE` →
  `EN_REVISION` → `EN_MANTENIMIENTO` → `RESUELTO`).
- `Mantenimiento`: áreaVerde (FK), fecha programada, estado (`PROGRAMADO` →
  `EN_CURSO` → `COMPLETADO`), responsable opcional, y los `Reporte` que resuelve.
- `Ciudadano`: se resuelve automáticamente por el email del JWT al crear un
  reporte (no se elige de un dropdown ni se manda por body) — se crea la fila la
  primera vez que esa persona reporta algo.

Regla de negocio: no se puede programar un mantenimiento sobre un área que ya está
`EN_MANTENIMIENTO` (`AreaEnMantenimientoException` → 409). Al completar un
mantenimiento, el área vuelve a `ACTIVA` y sus reportes asociados pasan a `RESUELTO`.

## Seguridad (lo crítico de la rúbrica)

- El backend es un **OAuth2 Resource Server**: valida el JWT que llega en cada
  request (`Authorization: Bearer <token>`) contra las claves públicas del tenant
  de Azure AD — firma, issuer, expiración (todo esto lo hace `NimbusJwtDecoder`
  automáticamente vía `issuer-uri`) y **audiencia** (validador custom en
  [`AudienceValidator`](backend/src/main/java/com/pedidos360/config/AudienceValidator.java),
  para asegurar que el token fue emitido específicamente para esta API).
- Los roles de Azure AD (claim `roles` del token, App Roles) se mapean a
  `ROLE_<rol>` en [`AzureAdJwtAuthenticationConverter`](backend/src/main/java/com/pedidos360/config/AzureAdJwtAuthenticationConverter.java)
  y se usan en `@PreAuthorize` de cada endpoint (`ROLE_Admin`, `ROLE_Ciudadano`).
- Sin token o token inválido → **401**. Token válido pero rol insuficiente → **403**
  (ver `RestAuthEntryPoint` / `RestAccessDeniedHandler`).
- El frontend usa `MsalGuard` para proteger rutas y `MsalInterceptor` para adjuntar
  el token automáticamente — nunca se maneja el token a mano.

## Cómo correrlo local

El backend levanta por defecto con perfil `local` (H2 en memoria, sin necesidad de
RDS), pero **sí necesita un tenant real de Azure AD** para poder crear el
`JwtDecoder` (que arma el filtro de seguridad al bootear la app): no hay default a
`common`, a propósito — el endpoint multi-tenant `common` devuelve un issuer
"plantilla" que nunca matchea y el arranque falla con un error confuso. Con un
tenant de Azure AD gratuito (o el del punto siguiente) alcanza, aunque todavía no
tengas la SPA configurada:

```bash
cd pedidos360/backend
export AZURE_TENANT_ID=<tenant-id-real>
export AZURE_API_CLIENT_ID=<client-id-de-pedidos360-api>
mvn spring-boot:run
```

`mvn test` **no** necesita nada de esto: los tests reemplazan el `JwtDecoder` real
por un mock (ver [`ReporteControllerSecurityTest`](backend/src/test/java/com/pedidos360/controller/ReporteControllerSecurityTest.java)),
así que corren aislados de Azure AD.

```bash
cd pedidos360/frontend
npm install
npm start
```

Para probar el flujo real de login necesitás configurar Azure AD (siguiente sección) —
sin eso, `MsalGuard` va a redirigir a un login que nunca va a completar.

## Configurar Azure AD (obligatorio para el flujo end-to-end)

Necesitás **dos App Registrations** en el mismo tenant de Azure AD:

### 1. App Registration de la API (backend)

1. Azure Portal → Microsoft Entra ID → App registrations → New registration.
   Nombre: `pedidos360-api`. Sin redirect URI.
2. **Expose an API** → Set Application ID URI (queda como `api://<api-client-id>`).
   → Add a scope, ej. `AreasVerdes.ReadWrite`.
3. **App roles** → Create app role → `Admin` y `Ciudadano` (allowed member types:
   Users/Groups). Esto es lo que llega como claim `roles` en el token.
4. Anotar: **Tenant ID**, **Client ID de esta app (API)**.

### 2. App Registration de la SPA (frontend)

1. New registration. Nombre: `pedidos360-spa`.
   Platform: **Single-page application**, redirect URI `http://localhost:4200`
   (y la URL real cuando se despliegue).
2. **API permissions** → Add a permission → APIs de mi organización →
   `pedidos360-api` → seleccionar el scope `AreasVerdes.ReadWrite`.
3. **Enterprise applications** → `pedidos360-spa` → Users and groups → asignar
   usuarios de prueba con rol `Admin` o `Ciudadano` (los App Roles se asignan acá,
   no en la App Registration).
4. Anotar: **Client ID de esta app (SPA)**.

### 3. Configurar el backend

Variables de entorno (ver [`application.yml`](backend/src/main/resources/application.yml)):

| Variable | Valor |
|---|---|
| `AZURE_TENANT_ID` | Tenant ID de Azure AD |
| `AZURE_API_CLIENT_ID` | Client ID de `pedidos360-api` (se valida como `aud` del token) |
| `APP_PROFILE` | `local` (default, H2) o `prod` (Postgres/RDS) |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | Solo si `APP_PROFILE=prod` |

### 4. Configurar el frontend

Editar [`src/environments/environment.ts`](frontend/src/environments/environment.ts)
(y `environment.prod.ts` para el build de producción) con:

- `azureAd.tenantId` → Tenant ID
- `azureAd.clientId` → Client ID de `pedidos360-spa`
- `azureAd.apiScope` → `api://<api-client-id>/AreasVerdes.ReadWrite`
- `apiBaseUrl` → URL del backend (local: `http://localhost:8080/api`; en AWS: la
  URL del API Gateway)

Ningún valor de estos es secreto (son identificadores públicos de una app pública/SPA
con PKCE, no un client secret), pero igual se mantienen fuera del código de los
componentes para poder cambiarlos por ambiente.

## Endpoints

| Método | Ruta | Rol | Descripción |
|---|---|---|---|
| POST | `/api/reportes` | Admin, Ciudadano | Crea un reporte (el ciudadano se resuelve por email del token) |
| GET | `/api/reportes/mios` | Admin, Ciudadano | Reportes del usuario autenticado |
| GET | `/api/reportes` | Admin | Todos los reportes |
| PATCH | `/api/reportes/{id}/estado` | Admin | Cambia el estado de un reporte |
| GET | `/api/areas-verdes` | Admin, Ciudadano | Listado de áreas verdes |
| POST | `/api/areas-verdes` | Admin | Crea un área verde |
| PUT | `/api/areas-verdes/{id}` | Admin | Edita un área verde |
| POST | `/api/mantenimientos` | Admin | Programa un mantenimiento (asocia reportes pendientes) |
| GET | `/api/mantenimientos` | Admin | Lista mantenimientos |
| PATCH | `/api/mantenimientos/{id}/estado` | Admin | Cambia el estado (al completar, resuelve los reportes y reactiva el área) |
| GET | `/api/health` | público | Health check para el API Gateway |

## Despliegue en AWS (Academy Learner Lab)

Flujo: **Frontend (Angular build estático)** → **API Gateway** (valida/enruta) →
**EC2** (backend Spring Boot) → **RDS** (Postgres).

1. **RDS**: crear instancia Postgres, anotar host/puerto/nombre de BD. Security
   group debe permitir conexión entrante desde el security group de la EC2.
2. **EC2**: instancia Amazon Linux, instalar Java 17. Copiar el jar
   (`mvn clean package` genera `target/pedidos360-backend-0.0.1-SNAPSHOT.jar`) y
   correrlo con las variables de entorno de la sección anterior y `APP_PROFILE=prod`:
   ```bash
   java -jar pedidos360-backend-0.0.1-SNAPSHOT.jar
   ```
   (para que sobreviva al cierre de sesión, usar `nohup ... &` o un servicio systemd).
   El backend **no debe** quedar expuesto directamente a Internet — el security
   group de la EC2 solo permite tráfico desde el API Gateway / VPC Link.
3. **API Gateway**: crear una API (HTTP API alcanza) con una integración a la
   EC2 (vía VPC Link si la EC2 no tiene IP pública, o HTTP proxy directo a la IP
   privada/pública según cómo esté armado el Lab). Todas las rutas `/api/*`
   redirigen al backend. El endpoint público del API Gateway es el que va en
   `apiBaseUrl` del frontend.
4. **Frontend**: `npm run build` (usa `environment.prod.ts` vía file replacement)
   y subir el contenido de `dist/frontend/browser` a S3 + CloudFront, o a la misma
   EC2 sirviéndolo con nginx — lo que sea más simple para el Lab.

## Tests

```bash
cd pedidos360/backend && mvn test    # JUnit: lógica de negocio + 401/403/200
cd pedidos360/frontend && npm test   # Karma/Jasmine
```
