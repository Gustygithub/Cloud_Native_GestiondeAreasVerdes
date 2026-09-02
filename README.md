# Gestión de Áreas Verdes Ciudadanas

Proyecto del Parcial I (DSY1107 — Desarrollo Cloud Native I). Sistema de gestión de
áreas verdes municipales (plazas, parques, jardines) con arquitectura cloud-native:
frontend **Angular** + **dos microservicios** Spring Boot, autenticación vía Azure AD
(Microsoft Entra ID) con **MSAL**, protegidos con **API Gateway**, y despliegue en la nube.

> Nota: los paquetes Java conservan la raíz `com.pedidos360` (del scaffold inicial):
> `com.pedidos360.areas` y `com.pedidos360.reportes`. Es solo el nombre técnico interno;
> el dominio de negocio real es el de áreas verdes descrito abajo.

## Estructura

```
Cloud_Native_GestiondeAreasVerdes/
  ms-areas/      Microservicio de Áreas Verdes + Mantenimientos (Spring Boot 3, puerto 8082)
  ms-reportes/   Microservicio de Reportes + Ciudadanos      (Spring Boot 3, puerto 8081)
  frontend/      Angular 19 + @azure/msal-angular
```

## Arquitectura de microservicios

Dos microservicios **independientes**, cada uno con su propia base de datos y sus
propias responsabilidades (RNF05 / RNF07), ambos como **OAuth2 Resource Server** que
validan el mismo JWT de Azure AD:

| Microservicio | Entidades propias | Rutas que atiende |
|---|---|---|
| **ms-areas** | `AreaVerde`, `Mantenimiento` | `/api/areas-verdes/**`, `/api/mantenimientos/**` |
| **ms-reportes** | `Ciudadano`, `Reporte` | `/api/reportes/**` |

**Comunicación entre servicios (cross-service):** como los datos están repartidos, hay
dos referencias por ID (no relaciones JPA) resueltas con llamadas HTTP resilientes:

- Al **crear un reporte**, ms-reportes llama a ms-areas para validar que el área existe
  y guardar su nombre como snapshot ([`AreasClient`](ms-reportes/src/main/java/com/pedidos360/reportes/client/AreasClient.java)).
- Al **programar/completar un mantenimiento**, ms-areas llama a ms-reportes para cambiar
  el estado de los reportes asociados ([`ReportesClient`](ms-areas/src/main/java/com/pedidos360/areas/client/ReportesClient.java)),
  usando un **endpoint idempotente** (`PATCH /api/reportes/estado`).

**Robustez de esas llamadas (Resilience4j):**

- **Timeouts** acotados en el `RestClient` (no se cuelga esperando al otro servicio).
- **@Retry** con backoff: reintenta ante fallos transitorios (timeouts, 5xx).
- **@CircuitBreaker**: si el otro servicio está caído, abre el circuito y responde **503**
  en vez de acumular esperas.
- **Consistencia sin estado a medias**:
  - al *programar*, los cambios locales van dentro de una transacción y la llamada
    remota es el último paso; si falla, la transacción hace **rollback**.
  - al *completar*, se aplican primero los cambios remotos (reportes → `RESUELTO`) y
    solo si tienen éxito se confirman los locales ("remoto primero").
- **Propagación del JWT**: cada servicio reenvía el token del usuario en la llamada, así
  el servicio destino también autentica y autoriza (no hay un canal "sin seguridad").

## Modelo de dominio

Un **Ciudadano** reporta un problema (**Reporte**) sobre un **AreaVerde** (plaza,
parque o jardín). El Admin revisa los reportes y programa un **Mantenimiento** para
un área, asociando uno o más reportes pendientes a ese mantenimiento.

- `AreaVerde` (ms-areas): nombre, ubicación, tipo (`PLAZA`/`PARQUE`/`JARDIN`), estado
  (`ACTIVA` / `EN_MANTENIMIENTO` / `INACTIVA`).
- `Reporte` (ms-reportes): ciudadano (FK local), `areaVerdeId` + nombre (snapshot),
  descripción, categoría (`BASURA`, `PODA`, `ILUMINACION`, `JUEGOS_DANADOS`, `OTRO`),
  estado (`PENDIENTE` → `EN_REVISION` → `EN_MANTENIMIENTO` → `RESUELTO`).
- `Mantenimiento` (ms-areas): áreaVerde (FK local), fecha programada, estado
  (`PROGRAMADO` → `EN_CURSO` → `COMPLETADO`), responsable opcional, e IDs de los
  `Reporte` que resuelve.
- `Ciudadano` (ms-reportes): se resuelve automáticamente por el email del JWT al crear
  un reporte — se crea la fila la primera vez que esa persona reporta algo.

Reglas de negocio: no se puede programar un mantenimiento sobre un área que ya está
`EN_MANTENIMIENTO` (`AreaEnMantenimientoException` → 409). Al completar un mantenimiento,
el área vuelve a `ACTIVA` y sus reportes asociados pasan a `RESUELTO`. Un área
`INACTIVA` (deshabilitada por el Admin) no la ve el Ciudadano.

## Seguridad (lo crítico de la rúbrica)

- **Ambos microservicios** son **OAuth2 Resource Server**: validan el JWT de cada
  request (`Authorization: Bearer <token>`) contra las claves públicas del tenant de
  Azure AD — firma, issuer, expiración (`NimbusJwtDecoder` vía `issuer-uri`) y
  **audiencia** (validador custom `AudienceValidator`).
- Los roles de Azure AD (claim `roles`, App Roles) se mapean a `ROLE_<rol>`
  (`AzureAdJwtAuthenticationConverter`) y se usan en `@PreAuthorize` de cada endpoint
  (`ROLE_Admin`, `ROLE_Ciudadano`).
- Sin token o token inválido → **401**. Token válido pero rol insuficiente → **403**
  (`RestAuthEntryPoint` / `RestAccessDeniedHandler`). Servicio dependiente caído → **503**.
- El frontend usa `MsalGuard` para proteger rutas y `MsalInterceptor` para adjuntar el
  token automáticamente — nunca se maneja el token a mano.

## Cómo correrlo local

Cada microservicio levanta por defecto con perfil `local` (H2 en memoria, sin BD real),
pero **sí necesita un tenant real de Azure AD** para crear el `JwtDecoder` al bootear.
Levantá los dos backends (en dos terminales) y el frontend:

```bash
# Terminal 1 — ms-reportes (puerto 8081)
cd ms-reportes
export AZURE_TENANT_ID=<tenant-id-real>
export AZURE_API_CLIENT_ID=<client-id-de-la-app-API>
mvn spring-boot:run

# Terminal 2 — ms-areas (puerto 8082)
cd ms-areas
export AZURE_TENANT_ID=<tenant-id-real>
export AZURE_API_CLIENT_ID=<client-id-de-la-app-API>
mvn spring-boot:run

# Terminal 3 — frontend
cd frontend
npm install
npm start
```

`mvn test` **no** necesita Azure: los tests reemplazan el `JwtDecoder` real por un mock,
así que corren aislados.

### Modo demo del frontend (para probar sin Azure)

El frontend trae un **modo demo** (`demo: true` en `environment.ts`): login local
simulado (Ciudadano / Admin) y datos en memoria, para navegar toda la app sin Azure ni
backend. Para usar el login real y los microservicios, poné `demo: false`.

## Configurar Azure AD (obligatorio para el flujo end-to-end)

Necesitás **dos App Registrations** en el mismo tenant. **Una sola API** alcanza para
los dos microservicios: ambos validan el mismo token (mismo tenant y misma audiencia).

### 1. App Registration de la API

1. Azure Portal → Microsoft Entra ID → App registrations → New registration.
   Nombre: `areas-verdes-api`. Sin redirect URI.
2. **Expose an API** → Set Application ID URI (`api://<api-client-id>`) → Add a scope,
   ej. `AreasVerdes.ReadWrite`.
3. **App roles** → `Admin` y `Ciudadano` (allowed member types: Users/Groups). Es lo
   que llega como claim `roles` en el token.
4. Anotar: **Tenant ID**, **Client ID de la API**.

### 2. App Registration de la SPA (frontend)

1. New registration. Nombre: `areas-verdes-spa`.
   Platform: **Single-page application**, redirect URI `http://localhost:4200`.
2. **API permissions** → `areas-verdes-api` → scope `AreasVerdes.ReadWrite`.
3. **Enterprise applications** → `areas-verdes-spa` → Users and groups → asignar
   usuarios de prueba con rol `Admin` o `Ciudadano`.
4. Anotar: **Client ID de la SPA**.

### 3. Configurar los microservicios

Las **mismas** variables de entorno van en **los dos** servicios (ver los
`application.yml`):

| Variable | Valor |
|---|---|
| `AZURE_TENANT_ID` | Tenant ID de Azure AD |
| `AZURE_API_CLIENT_ID` | Client ID de `areas-verdes-api` (se valida como `aud` del token) |
| `APP_PROFILE` | `local` (default, H2) o `prod` (Azure Database for PostgreSQL) |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | Solo si `APP_PROFILE=prod` |
| `DB_SSLMODE` | Opcional; por defecto `require` (Azure exige SSL) |
| `MS_AREAS_URL` | (ms-reportes) URL de ms-areas — default `http://localhost:8082` |
| `MS_REPORTES_URL` | (ms-areas) URL de ms-reportes — default `http://localhost:8081` |

### 4. Configurar el frontend

Editar [`src/environments/environment.ts`](frontend/src/environments/environment.ts)
(y `environment.prod.ts`) con:

- `demo` → `false` para usar el login real de Azure.
- `azureAd.tenantId` → Tenant ID
- `azureAd.clientId` → Client ID de `areas-verdes-spa`
- `azureAd.apiScope` → `api://<api-client-id>/AreasVerdes.ReadWrite`
- `apiBaseUrl` → URL del **API Gateway** (que enruta a ambos microservicios).

Ningún valor es secreto (son IDs públicos de una SPA con PKCE), pero se mantienen fuera
del código para cambiarlos por ambiente.

## Endpoints

**ms-reportes** (`/api/reportes`)

| Método | Ruta | Rol | Descripción |
|---|---|---|---|
| POST | `/api/reportes` | Admin, Ciudadano | Crea un reporte (valida el área en ms-areas) |
| GET | `/api/reportes/mios` | Admin, Ciudadano | Reportes del usuario autenticado |
| GET | `/api/reportes` | Admin | Todos los reportes |
| PATCH | `/api/reportes/{id}/estado` | Admin | Cambia el estado de un reporte |
| PATCH | `/api/reportes/estado` | Admin | Cambio de estado en lote (idempotente, lo usa ms-areas) |

**ms-areas** (`/api/areas-verdes`, `/api/mantenimientos`)

| Método | Ruta | Rol | Descripción |
|---|---|---|---|
| GET | `/api/areas-verdes` | Admin, Ciudadano | Áreas (el Ciudadano no ve las `INACTIVA`) |
| POST | `/api/areas-verdes` | Admin | Crea un área verde |
| PUT | `/api/areas-verdes/{id}` | Admin | Edita un área verde |
| PATCH | `/api/areas-verdes/{id}/deshabilitar` | Admin | Deshabilita un área (RF06) |
| PATCH | `/api/areas-verdes/{id}/habilitar` | Admin | Reactiva un área |
| POST | `/api/mantenimientos` | Admin | Programa un mantenimiento (marca reportes en ms-reportes) |
| GET | `/api/mantenimientos` | Admin | Lista mantenimientos |
| PATCH | `/api/mantenimientos/{id}/estado` | Admin | Al completar, resuelve reportes y reactiva el área |

Ambos exponen `GET /api/health` (público) para el health check del API Gateway.

## Despliegue en la nube

Flujo: **Frontend (Angular estático)** → **API Gateway** (valida/enruta) →
**ms-areas** y **ms-reportes** (EC2) → **Azure Database for PostgreSQL**.

1. **Base de datos — Azure Database for PostgreSQL (Flexible Server)**: crear el
   servidor (cuenta *Azure for Students*), anotar `host`
   (`<nombre>.postgres.database.azure.com`), puerto (`5432`), BD, usuario y contraseña.
   En *Networking* habilitar el acceso desde el backend (regla de firewall). Azure
   **exige SSL** — el backend ya aplica `sslmode=require`. Cada microservicio usa su
   propia BD/esquema. Estos valores van en `DB_*` con `APP_PROFILE=prod`.
2. **Compute (EC2)**: instalar Java 17. Empaquetar cada servicio con `mvn clean package`
   (genera `ms-areas/target/ms-areas-0.0.1-SNAPSHOT.jar` y
   `ms-reportes/target/ms-reportes-0.0.1-SNAPSHOT.jar`) y correrlos con sus variables de
   entorno y `APP_PROFILE=prod`:
   ```bash
   java -jar ms-reportes-0.0.1-SNAPSHOT.jar   # 8081
   java -jar ms-areas-0.0.1-SNAPSHOT.jar      # 8082
   ```
   (usar `nohup ... &` o systemd). Los microservicios **no** se exponen directamente a
   Internet: solo aceptan tráfico desde el API Gateway / VPC Link (RNF12).
3. **API Gateway**: crear una API (HTTP API) que enrute por prefijo:
   - `/api/reportes/**` → ms-reportes (8081)
   - `/api/areas-verdes/**` y `/api/mantenimientos/**` → ms-areas (8082)

   El endpoint público del API Gateway es el que va en `apiBaseUrl` del frontend.
4. **Frontend**: `npm run build` (usa `environment.prod.ts`) y subir
   `dist/frontend/browser` a S3 + CloudFront o servirlo con nginx.

## Tests

```bash
cd ms-reportes && mvn test   # JUnit: 401/403/200 + lógica de reportes
cd ms-areas    && mvn test   # JUnit: reglas de mantenimiento + llamada cross-service
cd frontend    && npm test   # Karma/Jasmine
```
