# Gestión de Áreas Verdes Ciudadanas

Proyecto del Parcial I (DSY1107 — Desarrollo Cloud Native I). Sistema de gestión de
áreas verdes municipales (plazas, parques, jardines) con arquitectura cloud-native:
frontend **Angular** + **dos microservicios** Spring Boot, autenticación vía Azure AD
(Microsoft Entra ID) con **MSAL**, protegidos con **API Gateway**, y despliegue en la nube.

> Paquetes Java: `com.areasverdes.areas` (ms-areas) y `com.areasverdes.reportes` (ms-reportes).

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
  y guardar su nombre como snapshot ([`AreasClient`](ms-reportes/src/main/java/com/areasverdes/reportes/client/AreasClient.java)).
- Al **programar/completar un mantenimiento**, ms-areas llama a ms-reportes para cambiar
  el estado de los reportes asociados ([`ReportesClient`](ms-areas/src/main/java/com/areasverdes/areas/client/ReportesClient.java)),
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
pero **sí necesita un tenant real de Entra** para crear el `JwtDecoder` al bootear: al
arrancar descarga `<issuer>/.well-known/openid-configuration`, así que un issuer mal
escrito hace fallar el arranque (no el primer request).
Levantá los dos backends (en dos terminales) y el frontend:

```bash
# Terminal 1 — ms-reportes (puerto 8081)
cd ms-reportes
export AZURE_ISSUER_URI=https://5e8879be-9f66-466a-8706-2a4acaa1d3b4.ciamlogin.com/5e8879be-9f66-466a-8706-2a4acaa1d3b4/v2.0
export AZURE_API_CLIENT_ID=40ef3baa-b1f3-4edb-873f-2e39d821fa62
mvn spring-boot:run

# Terminal 2 — ms-areas (puerto 8082)
cd ms-areas
export AZURE_ISSUER_URI=https://5e8879be-9f66-466a-8706-2a4acaa1d3b4.ciamlogin.com/5e8879be-9f66-466a-8706-2a4acaa1d3b4/v2.0
export AZURE_API_CLIENT_ID=40ef3baa-b1f3-4edb-873f-2e39d821fa62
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

## Autenticación con Microsoft Entra External ID (CIAM)

Toda la seguridad del sistema se apoya en un único tenant de **Microsoft Entra External
ID**. Esta sección explica cómo reproducir la configuración desde cero.

### Por qué `ciamlogin.com` y no `login.microsoftonline.com`

El tenant **no es un tenant workforce** (el de una organización, con cuentas
corporativas), sino un tenant de **External ID / CIAM**, pensado para usuarios externos
con cuentas locales creadas dentro del propio tenant. Los dos tipos usan endpoints
distintos:

| | Host de autoridad | Issuer de los tokens |
|---|---|---|
| Workforce | `login.microsoftonline.com/<tenantId>` | `https://login.microsoftonline.com/<tenantId>/v2.0` |
| **External ID (este proyecto)** | `<nombre-tenant>.ciamlogin.com/<tenantId>` | `https://<tenantId>.ciamlogin.com/<tenantId>/v2.0` |

Si se apunta a `login.microsoftonline.com`, una **cuenta local** del tenant falla con
**`AADSTS500208`** ("The domain is not a valid login domain for the account type"): ese
endpoint solo sabe autenticar cuentas workforce y cuentas Microsoft, no las cuentas
locales de un tenant CIAM.

Dos detalles que se prestan a confusión:

- La **autoridad** del frontend usa el **nombre** del tenant como subdominio
  (`cristiancloudnative.ciamlogin.com`), pero el **issuer** que aparece dentro del token
  usa el **GUID** del tenant como subdominio
  (`https://5e8879be-9f66-466a-8706-2a4acaa1d3b4.ciamlogin.com/5e8879be-9f66-466a-8706-2a4acaa1d3b4/v2.0`).
  Son valores distintos y ambos son necesarios; el backend debe validar **el segundo**.
- MSAL solo confía en `login.microsoftonline.com` por defecto, así que el dominio CIAM
  hay que declararlo en **`knownAuthorities`** o rechaza la petición antes de enviarla.

Por eso el backend recibe el issuer **completo** por variable de entorno
(`AZURE_ISSUER_URI`) en vez de armarlo concatenando un host fijo con el tenant ID.

### Los dos App Registrations

Hacen falta **dos** registros en el mismo tenant, con responsabilidades distintas:

| | `areas-verdes-spa` (frontend) | `areas-verdes-api` (backend) |
|---|---|---|
| Client ID | `6200423c-0411-4fa5-9c11-cdf38959e059` | `40ef3baa-b1f3-4edb-873f-2e39d821fa62` |
| Plataforma | Single-page application, redirect URI `http://localhost:4200` | Sin redirect URI |
| Para qué sirve | Identifica a la app que **pide** los tokens | Identifica al recurso que se **protege** |
| Token que le corresponde | **ID token**: quién es el usuario (nombre, email, `roles`). Lo consume el propio Angular para pintar la UI y decidir qué menús mostrar. | **Access token**: permiso para llamar a la API. Viaja como `Authorization: Bearer` y es el único que validan los microservicios. |

**Un solo registro de API alcanza para los dos microservicios**: ambos validan el mismo
issuer y la misma audiencia, así que comparten el mismo access token.

Configuración mínima de cada uno:

1. **`areas-verdes-api`** → *Expose an API* → Application ID URI `api://40ef3baa-b1f3-4edb-873f-2e39d821fa62`
   → *Add a scope*: `access_as_user`. El scope completo que pide el frontend queda
   `api://40ef3baa-b1f3-4edb-873f-2e39d821fa62/access_as_user`.
2. **`areas-verdes-spa`** → *Authentication* → plataforma **Single-page application**,
   redirect URI `http://localhost:4200` → *API permissions* → `areas-verdes-api` →
   `access_as_user` (y *Grant admin consent*).

> El ID token nunca sirve para llamar a la API: su `aud` es el client ID de la SPA, y el
> `AudienceValidator` del backend espera el client ID de la API. Si el backend devuelve
> 401 con "audiencia inválida", casi siempre es que se mandó el ID token en vez del
> access token.

### App Roles: el valor tiene que coincidir en cuatro lugares

Los roles son **`Admin`** y **`Ciudadano`**, y **distinguen mayúsculas**. Hay que
crearlos (*App roles* → *Create app role*, allowed member types: Users/Groups) y
asignarlos a los usuarios (*Enterprise applications* → la app → *Users and groups*) en
**los dos App Registrations**:

- en **`areas-verdes-spa`**, para que el rol aparezca en el **ID token** y el frontend
  pueda ocultar/mostrar las vistas de administración;
- en **`areas-verdes-api`**, para que el rol aparezca en el **access token** y
  `@PreAuthorize` pueda autorizar la llamada.

Si el rol se define solo en uno de los dos, se produce el síntoma más típico: la UI se ve
completa pero el backend responde **403**, o al revés.

El string `Admin` / `Ciudadano` debe ser **idéntico** en estos cuatro lugares:

| # | Dónde | Valor |
|---|---|---|
| 1 | App role de `areas-verdes-spa` (portal) | `Admin` / `Ciudadano` |
| 2 | App role de `areas-verdes-api` (portal) | `Admin` / `Ciudadano` |
| 3 | `@PreAuthorize` en los controllers | `hasAuthority('ROLE_Admin')` |
| 4 | Guards y `*ngIf` del frontend | `hasRole('Admin')` |

El prefijo `ROLE_` no viene de Azure: lo agrega `AzureAdJwtAuthenticationConverter` al
leer el claim `roles` (`Admin` → autoridad `ROLE_Admin`). Por eso en el portal se escribe
`Admin` a secas y en Spring se escribe `ROLE_Admin`.

### Variables de entorno de los microservicios

Las **mismas** variables van en **los dos** servicios (ver los `application.yml`):

| Variable | Valor |
|---|---|
| `AZURE_ISSUER_URI` | Issuer completo del tenant CIAM: `https://<tenantId>.ciamlogin.com/<tenantId>/v2.0` |
| `AZURE_API_CLIENT_ID` | Client ID de `areas-verdes-api` (se valida como `aud` del token) |
| `APP_PROFILE` | `local` (default, H2) o `prod` (Azure Database for PostgreSQL) |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | Solo si `APP_PROFILE=prod` |
| `DB_SSLMODE` | Opcional; por defecto `require` (Azure exige SSL) |
| `MS_AREAS_URL` | (ms-reportes) URL de ms-areas — default `http://localhost:8082` |
| `MS_REPORTES_URL` | (ms-areas) URL de ms-reportes — default `http://localhost:8081` |

Ejemplo con los valores reales de este proyecto:

```bash
export AZURE_ISSUER_URI=https://5e8879be-9f66-466a-8706-2a4acaa1d3b4.ciamlogin.com/5e8879be-9f66-466a-8706-2a4acaa1d3b4/v2.0
export AZURE_API_CLIENT_ID=40ef3baa-b1f3-4edb-873f-2e39d821fa62

cd ms-reportes && mvn spring-boot:run   # 8081
cd ms-areas    && mvn spring-boot:run   # 8082
```

Si falta `AZURE_ISSUER_URI`, el servicio no arranca y lanza un `IllegalStateException`
explícito en vez de aceptar tokens sin validar.

### Configurar el frontend

En [`src/environments/environment.ts`](frontend/src/environments/environment.ts) (y su
equivalente `environment.prod.ts`):

- `demo` → `false` para usar el login real de Entra.
- `azureAd.tenantId` → `5e8879be-9f66-466a-8706-2a4acaa1d3b4`
- `azureAd.clientId` → Client ID de `areas-verdes-spa`
- `azureAd.ciamDomain` → `cristiancloudnative.ciamlogin.com`
- `azureAd.apiScope` → `api://40ef3baa-b1f3-4edb-873f-2e39d821fa62/access_as_user`
- `areasApiBaseUrl` / `reportesApiBaseUrl` → URLs de los microservicios (o del API Gateway).

Ningún valor es secreto (son IDs públicos de una SPA con PKCE), pero se mantienen fuera
del código para cambiarlos por ambiente.

### Cómo verificar que quedó bien

1. Levantar todo y **iniciar sesión** con un usuario del tenant que tenga rol asignado.
2. En el navegador, DevTools → *Application* → *Local Storage* → buscar la entrada de
   MSAL cuyo `credentialType` es `AccessToken` y copiar su campo `secret`.
   (También sirve la pestaña *Network*: el header `Authorization: Bearer <token>` de
   cualquier llamada a `/api/...`.)
3. Pegar el token en **<https://jwt.ms>** y revisar el payload:

| Claim | Debe valer | Si está mal |
|---|---|---|
| `iss` | `https://5e8879be-9f66-466a-8706-2a4acaa1d3b4.ciamlogin.com/5e8879be-9f66-466a-8706-2a4acaa1d3b4/v2.0` | No coincide con `AZURE_ISSUER_URI` → **401**. Ojo con el subdominio GUID vs. nombre del tenant. |
| `aud` | `40ef3baa-b1f3-4edb-873f-2e39d821fa62` | Si trae el client ID de la SPA, se copió el **ID token** y no el access token → **401**. |
| `roles` | `["Admin"]` o `["Ciudadano"]` | Si no aparece, el App Role no está creado o no está asignado al usuario en `areas-verdes-api` → **403**. |
| `scp` | `access_as_user` | Si falta, el frontend no pidió el scope de la API. |

Un chequeo rápido sin navegador, ya con el token en mano:

```bash
curl -i http://localhost:8081/api/reportes -H "Authorization: Bearer <access-token>"
# 200 con rol Admin · 403 con rol Ciudadano · 401 sin token o con token inválido
```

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
