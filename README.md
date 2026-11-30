# Gestión de Áreas Verdes Ciudadanas

Proyecto del Parcial I (DSY1107 — Desarrollo Cloud Native I). Sistema de gestión de
áreas verdes municipales (plazas, parques, jardines) con arquitectura cloud-native:
frontend **Angular** + **cinco microservicios** Spring Boot (dos de negocio, uno que
administra RabbitMQ, uno de métricas en tiempo real sobre Apache Kafka y uno que administra
Kafka), autenticación vía Azure AD (Microsoft Entra ID) con **MSAL**, protegidos con
**API Gateway**, y despliegue en la nube. La mensajería combina **RabbitMQ** (comandos, RPC,
Pub/Sub, DLQ) con **Apache Kafka** (streaming de eventos, analítica y replay; ver
[Streaming con Apache Kafka](#streaming-con-apache-kafka)).

> Paquetes Java: `com.areasverdes.areas` (ms-areas), `com.areasverdes.reportes` (ms-reportes),
> `com.areasverdes.rabbitadmin` (ms-rabbit-admin), `com.areasverdes.metricas` (ms-metricas)
> y `com.areasverdes.kafkaadmin` (ms-kafka-admin).

## Estructura

```
Cloud_Native_GestiondeAreasVerdes/
  ms-areas/        Microservicio de Áreas Verdes + Mantenimientos (Spring Boot 3, puerto 8082)
  ms-reportes/     Microservicio de Reportes + Ciudadanos      (Spring Boot 3, puerto 8081)
  ms-rabbit-admin/ Microservicio administrador de RabbitMQ: colas, exchanges y bindings por REST
                   (Spring Boot 3, puerto 8083, sin base de datos)
  ms-metricas/     Métricas en tiempo real calculadas desde los streams de Kafka: REST + SSE y
                   simulador de carga (Spring Boot 3, puerto 8084, sin base de datos)
  ms-kafka-admin/  Microservicio administrador de Kafka: tópicos, configs y consumer groups por REST
                   (Spring Boot 3, puerto 8085, sin base de datos)
  frontend/        Angular 19 + @azure/msal-angular
  docker-compose.yml        Clúster RabbitMQ de 2 nodos (rabbit1 + rabbit2, solo desarrollo local); variables en .env.example
  docker-compose-kafka.yml  ZooKeeper + 3 brokers Kafka + kafka-init + Kafka UI (solo desarrollo local)
  scripts/kafka/            Scripts replicables: crear tópicos, describir clúster/lag, cambiar config, reset de offsets
```

## Arquitectura de microservicios

Cinco microservicios **independientes**. Dos son de negocio, cada uno con su propia base de
datos y sus propias responsabilidades (RNF05 / RNF07); `ms-rabbit-admin` es el
**microservicio administrador de RabbitMQ** y administra la topología del broker (colas,
exchanges y bindings; ver
[Microservicio administrador de RabbitMQ](#microservicio-administrador-de-rabbitmq)),
`ms-metricas` calcula métricas en tiempo real sobre Kafka y `ms-kafka-admin` administra Kafka
(ninguno de estos tres tiene base de datos). Los cinco son **OAuth2 Resource Server** que
validan el mismo JWT de Azure AD:

| Microservicio | Entidades propias | Rutas que atiende |
|---|---|---|
| **ms-areas** | `AreaVerde`, `Mantenimiento` | `/api/areas-verdes/**`, `/api/mantenimientos/**` |
| **ms-reportes** | `Ciudadano`, `Reporte` | `/api/reportes/**` |
| **ms-rabbit-admin** (administrador de RabbitMQ) | ninguna (sin base de datos; administra colas, exchanges y bindings del broker) | `/api/admin/queues/**`, `/api/admin/exchanges/**`, `/api/admin/bindings/**` |
| **ms-metricas** (métricas en tiempo real) | ninguna (estado en memoria + tópico compactado `areasverdes.metricas.area`) | `/api/metricas/**` (REST, SSE y simulador) |
| **ms-kafka-admin** (administrador de Kafka) | ninguna (sin base de datos; administra tópicos y consumer groups vía `AdminClient`) | `/api/kafka/cluster`, `/api/kafka/topics/**`, `/api/kafka/consumer-groups/**` |

ms-areas y ms-reportes además **producen y consumen streams de Kafka** (auditoría y analítica
por área) sin tocar sus flujos de RabbitMQ; ver [Streaming con Apache Kafka](#streaming-con-apache-kafka).

**Comunicación entre servicios (cross-service):** como los datos están repartidos, hay
dos referencias por ID (no relaciones JPA): una se resuelve con una consulta **síncrona**
(Request/Reply sobre RabbitMQ, o HTTP) y la otra con eventos **asíncronos** en RabbitMQ:

- Al **crear un reporte**, ms-reportes consulta a ms-areas para validar que el área existe
  y guardar su nombre como snapshot. Por defecto lo hace con
  [mensajería síncrona (Request/Reply)](#mensajería-síncrona-requestreply)
  ([`AreasRpcClient`](ms-reportes/src/main/java/com/areasverdes/reportes/client/AreasRpcClient.java));
  con `app.areas.consulta-modo=http` usa la llamada HTTP original
  ([`AreasClient`](ms-reportes/src/main/java/com/areasverdes/reportes/client/AreasClient.java)).
- Al **programar/completar un mantenimiento**, ms-areas **publica un evento** en RabbitMQ y
  ms-reportes lo consume para cambiar el estado de los reportes asociados. Ver
  [Mensajería con RabbitMQ](#mensajería-con-rabbitmq). (Antes era una llamada HTTP con
  [`ReportesClient`](ms-areas/src/main/java/com/areasverdes/areas/client/ReportesClient.java),
  que se conserva pero ya no usa ese flujo).

**Robustez de la llamada HTTP (Resilience4j, modo `http`):**

- **Timeouts** acotados en el `RestClient` (no se cuelga esperando al otro servicio).
- **@Retry** con backoff: reintenta ante fallos transitorios (timeouts, 5xx).
- **@CircuitBreaker**: si el otro servicio está caído, abre el circuito y responde **503**
  en vez de acumular esperas.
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

- **Los cinco microservicios** son **OAuth2 Resource Server**: validan el JWT de cada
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
Primero los brokers (RabbitMQ y Kafka), después los cinco microservicios (uno por terminal) y
el frontend. `ms-rabbit-admin` es el microservicio administrador de RabbitMQ y forma parte de la
solución: el flujo de mensajería entre `ms-areas` y `ms-reportes` funciona sin él, pero es el
componente que crea y elimina colas, exchanges y bindings (ver
[su sección](#microservicio-administrador-de-rabbitmq)):

```bash
# Terminal 0 — RabbitMQ (raíz del repo)
docker compose up -d

# Terminal 0b — Apache Kafka: ZooKeeper + 3 brokers + kafka-init + Kafka UI (raíz del repo)
docker compose -f docker-compose-kafka.yml up -d
docker compose -f docker-compose-kafka.yml ps -a kafka-init   # debe decir 'Exited (0)'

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

# Terminal 3 — ms-rabbit-admin, administrador de RabbitMQ (puerto 8083)
cd ms-rabbit-admin
export AZURE_ISSUER_URI=https://5e8879be-9f66-466a-8706-2a4acaa1d3b4.ciamlogin.com/5e8879be-9f66-466a-8706-2a4acaa1d3b4/v2.0
export AZURE_API_CLIENT_ID=40ef3baa-b1f3-4edb-873f-2e39d821fa62
mvn spring-boot:run

# Terminal 4 — ms-metricas, métricas en tiempo real sobre Kafka (puerto 8084)
cd ms-metricas
export AZURE_ISSUER_URI=https://5e8879be-9f66-466a-8706-2a4acaa1d3b4.ciamlogin.com/5e8879be-9f66-466a-8706-2a4acaa1d3b4/v2.0
export AZURE_API_CLIENT_ID=40ef3baa-b1f3-4edb-873f-2e39d821fa62
mvn spring-boot:run

# Terminal 5 — ms-kafka-admin, administrador de Kafka (puerto 8085)
cd ms-kafka-admin
export AZURE_ISSUER_URI=https://5e8879be-9f66-466a-8706-2a4acaa1d3b4.ciamlogin.com/5e8879be-9f66-466a-8706-2a4acaa1d3b4/v2.0
export AZURE_API_CLIENT_ID=40ef3baa-b1f3-4edb-873f-2e39d821fa62
mvn spring-boot:run

# Terminal 6 — frontend
cd frontend
npm install
npm start
```

Conviene levantar Kafka (Terminal 0b) **antes** que ms-reportes y ms-areas: ambos publican y
consumen streams de Kafka (bootstrap por defecto `localhost:9092,localhost:9093,localhost:9094`,
variable `KAFKA_BOOTSTRAP_SERVERS`). Si Kafka no está, el negocio y RabbitMQ siguen funcionando
(ver [Productores](#productores-cuándo-publica-cada-servicio)); con `KAFKA_HABILITADO=false` un
servicio no crea listeners ni tópicos y sus productores solo registran en el log.

`mvn test` **no** necesita Azure, RabbitMQ ni el clúster Kafka de Docker: los tests reemplazan
el `JwtDecoder` real y el `RabbitTemplate` por mocks, y los de Kafka
(`KafkaStreamingIntegrationTest`, `KafkaMensajeriaIntegracionTest`, `KafkaMetricasIntegrationTest`,
`KafkaAdminIntegracionTest`) usan el broker embebido de `spring-kafka-test` (RF 1), así que corren
aislados.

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

Las **mismas** variables `AZURE_*` van en **los tres** servicios (ver los `application.yml`; las
variables propias de `ms-rabbit-admin` están en [su sección](#configuración-de-ms-rabbit-admin)):

| Variable | Valor |
|---|---|
| `AZURE_ISSUER_URI` | Issuer completo del tenant CIAM: `https://<tenantId>.ciamlogin.com/<tenantId>/v2.0` |
| `AZURE_API_CLIENT_ID` | Client ID de `areas-verdes-api` (se valida como `aud` del token) |
| `APP_PROFILE` | `local` (default, H2) o `prod` (Azure Database for PostgreSQL) |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` | Solo si `APP_PROFILE=prod` |
| `DB_SSLMODE` | Opcional; por defecto `require` (Azure exige SSL) |
| `MS_AREAS_URL` | (ms-reportes) URL de ms-areas — default `http://localhost:8082` (solo modo `http`) |
| `OUTBOX_RELAY_HABILITADO` | Ciclo programado del outbox (default `true`); ver [Outbox](#ack-del-productor-y-transactional-outbox) |
| `AREAS_CONSULTA_MODO` | (ms-reportes) `rabbit` (default, Request/Reply) o `http` — ver [Request/Reply](#mensajería-síncrona-requestreply) |
| `MS_REPORTES_URL` | (ms-areas) URL de ms-reportes — default `http://localhost:8081` |
| `RABBITMQ_URL` | Broker AMQP — default `amqp://guest:guest@localhost:5672/` (ver [Mensajería](#mensajería-con-rabbitmq)) |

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

**Consultas alimentadas por Kafka en ms-areas y ms-reportes** (solo Admin)

| Método | Ruta | Servicio | Descripción |
|---|---|---|---|
| GET | `/api/areas-verdes/estadisticas` | ms-areas | Estadística histórica de todas las áreas (grupo `areas-reportes-sync`) |
| GET | `/api/areas-verdes/{id}/estadisticas` | ms-areas | Estadística de un área: `reportesRecibidosTotal`, `reportesResueltosTotal`, `ultimoReporteEn`, ... |
| GET | `/api/reportes/auditoria-mantenimientos?limit=50` | ms-reportes | Últimos registros de auditoría de mantenimientos (grupo `reportes-auditoria`; `limit` entre 1 y 200) |

**ms-metricas** (`/api/metricas`, puerto 8084, solo Admin) y **ms-kafka-admin** (`/api/kafka`,
puerto 8085, solo Admin): ver sus tablas en [ms-metricas](#ms-metricas-métricas-en-tiempo-real) y
[ms-kafka-admin](#ms-kafka-admin-microservicio-administrador-de-kafka). Ambos exponen también
`GET /api/health` (público).

## Mensajería con RabbitMQ

El flujo de mantenimientos es **asíncrono**: ms-areas (productor) publica eventos y
ms-reportes (consumidor) reacciona. Se usa Spring AMQP con un **DirectExchange**: cada
mensaje llega a las colas cuyo binding tiene exactamente su routing key.

### Topología

```
                    ms-areas (productor)
                            │  MantenimientoEventPublisher
                            │  convertAndSend(exchange, routingKey, MantenimientoEvent)
                            ▼
          ┌───────────────────────────────────────┐
          │  areas.mantenimiento.exchange (direct) │
          └───────────────────────────────────────┘
             │                   │                   │
   rk: mantenimiento     rk: mantenimiento   rk: mantenimiento
       .programado           .completado         .completado
             │                   │                   │
             ▼                   ▼                   ▼
   ┌──────────────────────────────────┐   ┌────────────────────────────────────┐
   │  reportes.mantenimiento.queue    │   │  notificaciones.completado.queue   │
   │  (2 bindings)                    │   │  (1 binding)                       │
   └──────────────────────────────────┘   └────────────────────────────────────┘
             │                                        │
             ▼                                        ▼
   MantenimientoEventListener               MantenimientoEventListener
     .actualizarReportes()                    .notificarCiudadanos()
     PROGRAMADO → EN_MANTENIMIENTO            "[NOTIFICACIÓN] Reporte #X resuelto,
     COMPLETADO → RESUELTO                     avisar a <email>"
             │                                        │
             │  NACK (no recuperable) o 3 intentos fallidos │
             │  x-dead-letter-exchange + routing key propia │
             ▼                                        ▼
          areas.mantenimiento.dlx (direct)
             ├─ rk: reportes.mantenimiento.queue.dlq ────▶ reportes.mantenimiento.queue.dlq
             └─ rk: notificaciones.completado.queue.dlq ─▶ notificaciones.completado.queue.dlq
```

Cada cola de trabajo tiene **su propia DLQ** (`<cola>.dlq`), enlazada al DLX con su nombre
como routing key: lo que muere en una cola llega solo a su DLQ (ver
[Confirmación manual y una DLQ por cola](#confirmación-manual-y-una-dlq-por-cola)).

| Pieza | Dónde |
|---|---|
| Nombres (exchange, colas, routing keys) | `RabbitNames` en cada servicio (ms-areas solo conoce exchange + routing keys) |
| Exchange (productor) | [`ms-areas/.../config/RabbitMQConfig.java`](ms-areas/src/main/java/com/areasverdes/areas/config/RabbitMQConfig.java) |
| Exchange, colas, bindings, DLX/DLQ | [`ms-reportes/.../config/RabbitMQConfig.java`](ms-reportes/src/main/java/com/areasverdes/reportes/config/RabbitMQConfig.java) |
| Evento | `MantenimientoEvent` (record en `event/` de **cada** servicio: `mantenimientoId`, `areaVerdeId`, `reporteIds`, `estado`, `ocurridoEn`) |
| Publicación | `MantenimientoService` → `MantenimientoEventPublisher` → **outbox** (misma transacción) → `OutboxRelay` → exchange, con publisher confirms (ver [Ack del productor y Transactional Outbox](#ack-del-productor-y-transactional-outbox)) |
| Consumo | [`MantenimientoEventListener`](ms-reportes/src/main/java/com/areasverdes/reportes/event/MantenimientoEventListener.java) |

Detalles:

- Los mensajes viajan como **JSON** (`Jackson2JsonMessageConverter`). ms-reportes usa
  `TypePrecedence.INFERRED`: ignora el header `__TypeId__` (que trae la clase de ms-areas)
  y deserializa al tipo del parámetro del listener. No se comparten clases Java.
- Listeners de trabajo: confirmación **manual** (`basicAck` / `basicNack`), `prefetch: 10`, **3 intentos**
  con backoff (1 s, 2 s) y `default-requeue-rejected: false`. Un error no recuperable (p. ej. un
  `estado` desconocido) se rechaza de inmediato con `basicNack(requeue=false)`; uno recuperable se
  reintenta y, agotados los intentos, va a la **DLQ de su cola** en vez de reintentarse en bucle.
  Detalle en [Confirmación manual y una DLQ por cola](#confirmación-manual-y-una-dlq-por-cola).
- Los mensajes no traen JWT: el listener llama a `ReporteService`, que no tiene
  `@PreAuthorize` (los roles se chequean solo en el controller). Ese camino no se expone
  por REST.

### Confirmación manual y una DLQ por cola

#### ACK explícito (`acknowledge-mode: MANUAL`)

Los listeners de **trabajo** (`actualizarReportes`, `notificarCiudadanos`, `avisarCuadrillaPoda`,
`auditar` en ms-reportes y `alRecibirEventoDeReporte` en ms-areas) usan la container factory
`rabbitManualAckContainerFactory`: reciben el `Channel` y el `DELIVERY_TAG` y confirman cada mensaje
ellos mismos. El servidor RPC (`ConsultaAreaRpcServer`) **sigue en `auto`**: su respuesta se publica al
volver el método, y ahí el container confirma solo. La factory manual hereda de
`spring.rabbitmq.listener.simple.*` el `prefetch` y el retry.

Cada mensaje termina en **una** de estas decisiones, y todas quedan en el log
([`ConfirmacionManual`](ms-reportes/src/main/java/com/areasverdes/reportes/mensajeria/ConfirmacionManual.java)):

| Situación | Decisión | Log |
|---|---|---|
| Se procesó bien | `basicAck(tag, false)` | `[ACK] cola=… tag=… procesado correctamente (intento 1/3)` |
| Error **no recuperable**: estado de mantenimiento desconocido, routing key inesperada, área inexistente, evento sin `reporteId`/`areaVerdeId`, cuerpo vacío | `basicNack(tag, false, requeue=false)` → DLQ de la cola, **sin gastar reintentos** | `[NACK] cola=… tag=… error no recuperable: … → va a la DLQ <cola>.dlq` |
| Error **recuperable** (BD caída, timeout…) | la excepción sube al retry del container (3 intentos, backoff 1 s y 2 s) | `[REINTENTO] cola=… intento 1/3 falló (…): se reintentará con backoff` |
| Reintentos agotados | `basicNack(requeue=false)` → DLQ de la cola | `[REINTENTO] … intento 3/3 … fue el último` y `[DLQ] cola=… reintentos agotados (…) → basicNack sin reencolar → DLQ <cola>.dlq` |

**Por qué hay un `MessageRecoverer` propio** ([`ReintentosAgotadosRecoverer`](ms-reportes/src/main/java/com/areasverdes/reportes/mensajeria/ReintentosAgotadosRecoverer.java)).
En `MANUAL` el container solo hace `basicNack` cuando la excepción que le llega es, ella misma, una
`AmqpRejectAndDontRequeueException` con `rejectManual=true`. El recoverer por defecto de Spring Boot
(`RejectAndDontRequeueRecoverer`) la **envuelve** en una `ListenerExecutionFailedException`: en `auto` no
importa, pero en `MANUAL` el container no haría nada y el mensaje quedaría **sin ack** (*unacked*) hasta
cerrar el canal. El recoverer propio lanza la excepción directamente; Spring Boot lo toma solo por ser el
único bean `MessageRecoverer`. Un test unitario documenta ambos comportamientos.

**Comprobado contra un RabbitMQ real** (`ConfirmacionManualBrokerIT` en ms-reportes y ms-areas, ver
[Pruebas contra un broker real](#prueba-contra-un-broker-real-opcional)): al detener los consumidores, los
mensajes que quedaran sin ack volverían a su cola; en los tres casos la cola de origen queda en 0.
Un éxito da un solo `[ACK]`; un error no recuperable, un solo `[NACK]` y ningún `[REINTENTO]`; uno
recuperable, **exactamente 3** `[REINTENTO]` (no 3×3) y un `[DLQ]`.

#### Una dead letter queue por cola

| Cola de trabajo | DLQ | Routing key en `areas.mantenimiento.dlx` | La declara |
|---|---|---|---|
| `reportes.mantenimiento.queue` | `reportes.mantenimiento.queue.dlq` | `reportes.mantenimiento.queue.dlq` | ms-reportes |
| `notificaciones.completado.queue` | `notificaciones.completado.queue.dlq` | `notificaciones.completado.queue.dlq` | ms-reportes |
| `cuadrilla.poda.queue` | `cuadrilla.poda.queue.dlq` | `cuadrilla.poda.queue.dlq` | ms-reportes |
| `auditoria.reportes.queue` | `auditoria.reportes.queue.dlq` | `auditoria.reportes.queue.dlq` | ms-reportes |
| `areas.reportes.queue` | `areas.reportes.queue.dlq` | `areas.reportes.queue.dlq` | **ms-areas** |
| `areas.consulta.queue` (RPC) | — (sin DLQ a propósito: los errores se responden) | — | ms-areas |

- La routing key con la que cada cola hace dead-letter es **el nombre de su DLQ** (`RabbitNames.dlqDe(cola)`),
  así que un mensaje muerto llega solo a la DLQ de su cola de origen. Las DLQ son durables y sin argumentos
  propios; su retención sale de la política `retencion-dlq` (ver [Retención](#políticas-de-retención)).
- Quien declara una cola declara también su DLQ y su binding: un dead-letter sin binding se **descarta en
  silencio**, y así no depende de qué servicio arrancó primero.
- Los nombres están en `RabbitNames` (uno por servicio) y la lista que administra y vigila ms-reportes, en
  `mensajeria.dlq.colas` del `application.yml`. ms-rabbit-admin las tiene [protegidas](#recursos-protegidos).
- Los endpoints `/api/admin/dlq` aceptan `?cola=` (ver [Endpoints](#endpoints-solo-rol-admin)); sin parámetro
  actúan sobre todas, así que el panel de Mensajería funciona igual.

#### ⚠ Migración: borrar las colas viejas antes de arrancar

Cambiar los argumentos de una cola que **ya existe** en el broker da `PRECONDITION_FAILED`. Las colas de
trabajo cambian su `x-dead-letter-routing-key` (antes todas usaban `mantenimiento.dead`), así que un broker
levantado con la versión anterior rechaza a los servicios al declararlas:

```
PRECONDITION_FAILED - inequivalent arg 'x-dead-letter-routing-key' for queue 'areas.reportes.queue' in vhost '/':
received 'areas.reportes.queue.dlq' but current is 'mantenimiento.dead'
```

Hay que partir de un broker sin esas colas. Con el de `docker compose`, **con los servicios detenidos**:

```bash
docker compose down -v     # borra el contenedor Y el volumen rabbitmq_data (colas y mensajes pendientes)
docker compose up -d       # vuelve a importar usuarios y políticas desde rabbitmq/definitions.json
```

`-v` elimina los mensajes que hubiera en las colas, incluida la antigua `areas.mantenimiento.dlq`. Si no
querés perder el broker, borrá a mano (panel *Queues*, o `rabbitmqctl delete_queue <nombre>`) las 5 colas de
trabajo (`reportes.mantenimiento.queue`, `notificaciones.completado.queue`, `cuadrilla.poda.queue`,
`auditoria.reportes.queue`, `areas.reportes.queue`) y la `areas.mantenimiento.dlq`. La API de ms-rabbit-admin
**no** sirve para esto: las 5 colas de trabajo están protegidas.

### Levantar el broker

```bash
docker compose up -d
```

Levanta el **clúster de 2 nodos** `rabbit1` + `rabbit2` (`rabbitmq:4.2-management`; ver
[Clúster de 2 nodos](#clúster-de-2-nodos)): AMQP en `5672` y `5673`, panel en `15672` y `15673`,
usuario/clave desde `.env` (por defecto `guest`/`guest`, solo local). Esperá a que `docker compose ps` muestre
ambos como `healthy`. Las colas las crean los servicios al conectarse, así que **arrancá ms-reportes y ms-areas
antes de publicar**: si el exchange no tiene colas enlazadas, los mensajes se descartan.

## Clúster de 2 nodos

`docker-compose.yml` define `rabbit1` y `rabbit2` con hostnames fijos, la misma cookie de Erlang, volúmenes
propios y healthcheck. [`rabbitmq/cluster-entrypoint.sh`](rabbitmq/cluster-entrypoint.sh) hace que `rabbit2` ejecute
`stop_app` / `join_cluster rabbit@rabbit1` / `start_app` (no repite el join si ya es miembro) y que **ambos** nodos
importen las políticas de `rabbitmq/definitions.json`. El usuario lo crea la imagen desde `RABBITMQ_USER` /
`RABBITMQ_PASSWORD`. Las colas de trabajo, las 5 DLQ y la cola RPC son **quorum** (2 réplicas).

```bash
cp .env.example .env            # opcional en local; en la nube CAMBIAR usuario, clave y cookie
docker compose down -v          # SOLO si ya tenías el broker anterior: hay que recrear contenedores y volúmenes
docker compose up -d && docker compose ps
```

**Demostrarlo**: `docker compose exec rabbit1 rabbitmqctl cluster_status` (2 nodos en *Running Nodes*);
consolas http://localhost:15672 y http://localhost:15673 (*Overview → Nodes* lista los dos);
`docker compose exec rabbit1 rabbitmqctl list_queues name type members online leader` (todas `quorum` con
`[rabbit@rabbit1, rabbit@rabbit2]`). Los servicios usan `RABBITMQ_ADDRESSES` (por defecto
`localhost:5672,localhost:5673`) y reconectan al otro nodo; ms-rabbit-admin consulta la API de gestión de UN nodo
(`RABBITMQ_MGMT_URL`, `http://localhost:15673` para rabbit2).

**Credenciales en la nube**: `guest`/`guest` es solo para local. Definir `RABBITMQ_USER`, `RABBITMQ_PASSWORD` y
`RABBITMQ_ERLANG_COOKIE` propios (`.env` está en `.gitignore`) y **no exponer 5672 ni 15672 al público**.

### Decisiones sobre colas quorum (verificadas contra el broker)

- **Políticas**: `message-ttl` y `max-length` de `retencion-trabajo` / `retencion-dlq` siguen aplicando a colas quorum
  (TTL por política probado: el mensaje vence y llega a la DLQ).
- **`delivery-limit` en las DLQ**: en una cola quorum cada reencolado cuenta como entrega y pasado el límite
  (20 por defecto) el mensaje se descarta. `DlqAdminService` inspecciona con `basicGet` + `basicNack(requeue=true)`; sin
  remedio, un mensaje desaparecía antes de ~40 inspecciones. **Se eligió** `delivery-limit: -1` en `retencion-dlq` (las
  DLQ siguen replicadas). `ClusterBrokerIT` inspecciona 60 veces y comprueba que el mensaje sigue ahí (falla sin la política).
- **Cola RPC** (`areas.consulta.queue`): también quorum; es compatible (el `expiration` por mensaje vence igual; probado con
  `AreasRpcBrokerIT` con y sin ms-areas).
- **Contadores con retraso**: en colas quorum los conteos (`getQueueInfo`, `rabbitmqctl list_queues`) se actualizan con
  unos segundos de retraso; el panel puede mostrar un valor ligeramente atrasado.

### ⚠ Tolerancia a fallos con 2 nodos: lo que realmente pasa

Probado apagando `rabbit2` (`docker compose stop rabbit2`): **con un solo nodo vivo las colas quorum no tienen mayoría
(2 de 2)**. La conexión AMQP y `queueDeclarePassive` funcionan, pero las publicaciones **no se confirman** y la API de
gestión de `rabbit1` se cuelga. No se pierde nada: al volver `rabbit2` todo se recupera y se confirma de nuevo (el
outbox de ms-areas/ms-reportes reintenta lo no confirmado). Es decir, **2 nodos dan réplica de los datos, no
disponibilidad ante la caída de un nodo**; para eso hace falta un tercer nodo (mayoría 2 de 3). No se agregó por no estar
en el alcance pedido.

### Pendiente (retomar)

- Terminar de actualizar el resto del README: referencias a `RABBITMQ_URL`, a "usuario guest en definitions.json" y a
  `rabbitmq_data` (secciones Retención, Producción y ms-rabbit-admin) para que hablen de `RABBITMQ_ADDRESSES`, del script y de `rabbit1_data`/`rabbit2_data`.
- Faltan Dockerfiles / compose de los microservicios y del frontend (no existen en el repo).
- Decidir si se agrega un 3.er nodo para tolerancia real.
- Los ITs que dejan listeners vivos se corren de a uno (`-Dtest=<IT>`).

### Probar el flujo de punta a punta

1. `docker compose up -d` y luego los dos microservicios y el frontend (ver
   [Cómo correrlo local](#cómo-correrlo-local)).
2. Entrá como **Ciudadano** y creá un reporte (queda `PENDIENTE`).
3. Entrá como **Admin** y **programá un mantenimiento** para esa área, asociando el reporte.
   - log de ms-areas: `[OUTBOX] Evento #N registrado: mantenimiento.programado ...` y
     `[CONFIRM] Broker confirmó mantenimiento.programado (id outbox-areas-N)`
   - log de ms-reportes: `[RabbitMQ] reportes.mantenimiento.queue recibió mantenimiento #N en estado PROGRAMADO ...`
   - el reporte pasa a `EN_MANTENIMIENTO`.
4. **Completá el mantenimiento** (`PATCH /api/mantenimientos/{id}/estado` con `COMPLETADO`).
   - log de ms-areas: `... routing key 'mantenimiento.completado' ...`
   - log de ms-reportes: el mismo evento llega a **las dos** colas:
     `reportes.mantenimiento.queue recibió ... COMPLETADO` y
     `[NOTIFICACIÓN] Reporte #X resuelto, avisar a <email>`.
   - el reporte pasa a `RESUELTO` y el área vuelve a `ACTIVA`.
5. Abrí **http://localhost:15672** (`guest`/`guest`):
   - *Exchanges → areas.mantenimiento.exchange → Bindings*: los 3 bindings.
   - *Queues*: las 3 colas, con los mensajes publicados/entregados en los gráficos.
   - Para ver el dead letter, publicá a mano desde el exchange un mensaje con routing key
     `mantenimiento.programado`, propiedad `content_type = application/json` y payload
     `{"mantenimientoId":1,"reporteIds":[1],"estado":"CANCELADO"}`: el listener lo rechaza de
     inmediato (`[NACK]`, sin reintentos) y termina en `reportes.mantenimiento.queue.dlq`.

### Producción

Los dos servicios leen el broker de `RABBITMQ_URL` (`spring.rabbitmq.addresses`), p. ej.
`amqps://usuario:clave@host:5671/vhost` (TLS). Azure no ofrece RabbitMQ gestionado: se
puede usar un contenedor (Azure Container Apps / Container Instances con volumen), una VM
o un servicio externo como CloudAMQP. La clave va en la variable de entorno, nunca en el
repo.

### Consistencia eventual

- ms-areas **ya no espera** a ms-reportes: si ms-reportes está caído, el mantenimiento se
  programa igual y los mensajes esperan en la cola durable hasta que vuelva. A cambio,
  durante unos instantes el área puede figurar `EN_MANTENIMIENTO` mientras sus reportes
  todavía aparecen `PENDIENTE` (lo mismo con `RESUELTO` al completar).
- El evento se guarda en el **outbox** en la misma transacción que el mantenimiento: si hay
  rollback, no queda evento; si confirma, el `OutboxRelay` lo publica y lo reintenta hasta que
  el broker lo confirme, **aunque RabbitMQ esté caído** en ese momento. Ningún evento se pierde.
  Ver [Ack del productor y Transactional Outbox](#ack-del-productor-y-transactional-outbox).
- El consumidor es **idempotente** (`cambiarEstadoLote` aplica un estado fijo), así que
  una reentrega del mismo mensaje no causa daño.

## Administración, retención y alertas

Complementa la [mensajería](#mensajería-con-rabbitmq): qué hacer con los mensajes que
fallan, cuánto tiempo se guardan y cómo enterarse cuando algo anda mal. Todo vive en
ms-reportes (paquete `mensajeria/`) y en la sección **Mensajería** del Panel Admin.

### Endpoints (solo rol Admin)

Protegidos con `@PreAuthorize("hasAuthority('ROLE_Admin')")`, igual que el resto de los
endpoints de Admin: sin token → **401**, con rol Ciudadano → **403**. Si el broker no
responde → **503**.

| Método | Ruta | Qué hace |
|---|---|---|
| GET | `/api/admin/dlq/count[?cola=]` | Cantidad de mensajes (`getQueueInfo`): `{cola, mensajes, colas}`; `mensajes` es el total de las DLQ abarcadas y `colas` el detalle por DLQ |
| GET | `/api/admin/dlq?limit=20[&cola=]` | Lista mensajes **sin consumirlos**: body (JSON si se puede), contentType y `x-death`. El `limit` es el total entre las DLQ abarcadas |
| POST | `/api/admin/dlq/reprocesar?limit=N[&cola=]` | Republica cada mensaje **solo en la cola donde falló** y lo saca de su DLQ |
| DELETE | `/api/admin/dlq[?cola=]` | Purga las DLQ abarcadas; devuelve cuántos se eliminaron en total |
| GET | `/api/admin/mensajeria/estado` | Mensajes y consumidores por cola (trabajo y **cada DLQ**) + alertas activas |
| GET/POST | `/api/admin/dlq/simular-falla?activo=true\|false` | Interruptor de falla simulada (**solo perfil `local`**) |

**`?cola=` (opcional)**: el nombre de una DLQ (`cuadrilla.poda.queue.dlq`) o el de su cola de origen
(`cuadrilla.poda.queue`). **Sin parámetro, cada endpoint opera sobre todas las DLQ**, que es lo que usa el
panel Angular (no necesita cambios); con una cola desconocida responde **404** listando las válidas. Una DLQ
que todavía no existe en el broker (p. ej. la de ms-areas antes de que arranque) cuenta como vacía.

`limit` va de 1 a 500. Cada acción queda en el log con el prefijo `[DLQ]` y el usuario
que la pidió, p. ej. `[DLQ] admin@... solicitó reprocesar hasta 500 mensaje(s)`.

**Cómo funciona por dentro** ([`DlqAdminService`](ms-reportes/src/main/java/com/areasverdes/reportes/mensajeria/DlqAdminService.java)):

- **Listar sin consumir**: en un mismo canal hace `basicGet(dlq, autoAck=false)` hasta el
  límite y al final `basicNack(tag, false, requeue=true)` de cada uno: los mensajes vuelven
  a la DLQ intactos (quedan marcados como *redelivered*).
- **Reprocesar**: por cada mensaje toma de `x-death` la cola donde murió (`queue`) y lo publica
  en el **exchange por defecto** (`""`) con esa cola como routing key, con el mismo body y
  contentType. El exchange por defecto entrega directo a la cola cuyo nombre es la routing key,
  así que el mensaje vuelve **solo** a la cola que falló. Recién **cuando el broker confirmó la
  publicación** (*publisher confirms*) hace `basicAck` en la DLQ. Si la publicación falla, o la
  cola destino no existe (el exchange por defecto descartaría el mensaje sin avisar), el mensaje
  se devuelve a la DLQ y no se pierde. Se quitan los headers `x-death`/`x-first-death-*`/`x-last-death-*`
  y se suma 1 al header propio `x-dlq-reprocesos` para dejar trazabilidad.
- **Purgar**: `purgeQueue` de la DLQ.

### El header `x-death`

Cuando RabbitMQ hace dead-lettering de un mensaje le agrega `x-death`: una lista con una
entrada por cada par (cola, motivo), la más reciente primero:

| Campo | Ejemplo | Significado |
|---|---|---|
| `queue` | `reportes.mantenimiento.queue` | Cola de la que salió |
| `reason` | `rejected` / `expired` / `maxlen` | Rechazado sin reencolar / venció su TTL / la cola llegó a `max-length` |
| `count` | `1` | Cuántas veces murió en esa cola por ese motivo |
| `time` | `2026-10-10T11:15:13Z` | Cuándo |
| `exchange` | `areas.mantenimiento.exchange` | Exchange al que se publicó **originalmente** |
| `routing-keys` | `["mantenimiento.programado"]` | Routing key **original** |

El reproceso usa el campo `queue` de `x-death`: es la única forma de saber a qué cola
devolver el mensaje, porque el envelope en la DLQ solo trae la routing key de dead-letter
(el nombre de la propia DLQ, que lleva al DLX). `exchange` y `routing-keys` se muestran en el panel
como referencia, pero **no** se usan para republicar.

**¿Por qué el exchange por defecto y no el original?** Republicar en
`areas.mantenimiento.exchange` entregaría el mensaje a **todas** las colas enlazadas a su
routing key. Un `mantenimiento.completado` que falló solo en `reportes.mantenimiento.queue`
volvería a llegar también a `notificaciones.completado.queue` y la notificación al ciudadano
se repetiría. Con el exchange por defecto y `routing key = x-death[0].queue`, la cola que ya
lo procesó bien no lo vuelve a recibir.

### Políticas de retención

Se aplican con **políticas** de RabbitMQ y no con argumentos de cola: cambiar los argumentos
de una cola ya declarada provoca `PRECONDITION_FAILED`, mientras que una política se puede
cambiar en caliente sin tocar las colas ni el código. Están en
[`rabbitmq/definitions.json`](rabbitmq/definitions.json), que el broker importa al arrancar
(`load_definitions` en [`rabbitmq/rabbitmq.conf`](rabbitmq/rabbitmq.conf), montado en
`/etc/rabbitmq/conf.d/` para sumarse a la configuración de la imagen).

| Política | Pattern | `message-ttl` | `max-length` | Por qué |
|---|---|---|---|---|
| `retencion-dlq` | `^(reportes\.mantenimiento\|notificaciones\.completado\|areas\.reportes\|cuadrilla\.poda\|auditoria\.reportes)\.queue\.dlq$` | 604800000 (7 días) | 1000 | Da una semana para revisar y reprocesar; el tope evita que una falla masiva llene el disco. Se aplica a **cada** una de las 5 DLQ (el tope es por cola) |
| `retencion-trabajo` | `^(reportes\.mantenimiento\|notificaciones\.completado\|areas\.reportes\|cuadrilla\.poda\|auditoria\.reportes)\.queue$` | 86400000 (24 h) | 10000 | Un evento de más de un día ya no es "en tiempo real": mejor que vaya a la DLQ para revisarlo. Cubre las 5 colas de trabajo (mantenimientos y suscriptores Pub/Sub) |

- Como las colas de trabajo tienen `x-dead-letter-exchange`, un mensaje que **expira** o se
  descarta por **max-length** no se pierde: llega a la DLQ con `reason` `expired` o `maxlen`.
- En las DLQ (que no tienen DLX) lo que vence a los 7 días, o lo más viejo al superar 1000
  mensajes (`overflow: drop-head`, el comportamiento por defecto), **se descarta**.
- `definitions.json` incluye el usuario `guest` con permisos sobre `/`: cuando hay
  definiciones para cargar, RabbitMQ **no** crea el usuario por defecto.

Ver las políticas: panel → *Admin → Policies*, o
`docker compose exec rabbit1 rabbitmqctl list_policies`.

#### Aplicar un cambio de política sin recrear el contenedor

`definitions.json` se importa solo al **arrancar** el broker. Si el contenedor ya estaba
levantado cuando se agregaron las colas de [Publish/Subscribe](#publishsubscribe) al pattern
de `retencion-trabajo`, aplicalo en caliente (mismo nombre de política = se reemplaza):

```bash
docker compose exec rabbit1 rabbitmqctl set_policy retencion-trabajo '^(reportes\.mantenimiento|notificaciones\.completado|areas\.reportes|cuadrilla\.poda|auditoria\.reportes)\.queue$' '{"message-ttl":86400000,"max-length":10000}' --apply-to queues
```

Verificalo con `rabbitmqctl list_queues name policy`: las 5 colas de trabajo deben mostrar
`retencion-trabajo` y cada DLQ `retencion-dlq`. Las colas no se tocan: la política se aplica
sobre las existentes sin `PRECONDITION_FAILED`.

#### Demostrar la expiración en vivo (sin reiniciar)

1. Bajá el TTL de `retencion-trabajo` a 30 s (desde el panel, *Admin → Policies →
   retencion-trabajo*, cambiando `message-ttl` a `30000`, o por consola):
   ```bash
   docker compose exec rabbit1 rabbitmqctl set_policy retencion-trabajo '^(reportes\.mantenimiento|notificaciones\.completado|areas\.reportes|cuadrilla\.poda|auditoria\.reportes)\.queue$' '{"message-ttl":30000,"max-length":10000}' --apply-to queues
   ```
2. **Detené ms-reportes** (Ctrl+C) para que nadie consuma la cola.
3. Programá un mantenimiento desde el Panel Admin (ms-areas publica igual: no depende de ms-reportes).
4. Esperá 30 s. En el panel de RabbitMQ, `reportes.mantenimiento.queue` pasa de 1 a 0
   mensajes y `reportes.mantenimiento.queue.dlq` de 0 a 1.
5. Volvé a levantar ms-reportes y mirá la sección **Mensajería → Mensajes fallidos (DLQ)**:
   motivo **Expirado (TTL)**. Con *Reprocesar todos* se aplica normalmente.
6. **Restaurá la política** (24 h):
   ```bash
   docker compose exec rabbit1 rabbitmqctl set_policy retencion-trabajo '^(reportes\.mantenimiento|notificaciones\.completado|areas\.reportes|cuadrilla\.poda|auditoria\.reportes)\.queue$' '{"message-ttl":86400000,"max-length":10000}' --apply-to queues
   ```
   También se restaura sola con `docker compose restart rabbit1 rabbit2` (vuelve a importar
   `definitions.json`).

### Alertas

[`MensajeriaMonitor`](ms-reportes/src/main/java/com/areasverdes/reportes/mensajeria/MensajeriaMonitor.java)
revisa las colas cada 30 s (`@Scheduled`, habilitado con `@EnableScheduling` en
`SchedulingConfig`) usando `getQueueInfo`:

| Condición | Log |
|---|---|
| Alguna DLQ con más de `umbral-dlq` mensajes (cada DLQ alerta por separado) | `WARN [ALERTA] DLQ <cola>.dlq con N mensajes sin procesar` |
| Cola de trabajo con más de `umbral-acumulacion` mensajes | `WARN [ALERTA] Acumulación en <cola>` |
| Cola de trabajo con menos de `min-consumidores` | `WARN [ALERTA] <cola> sin consumidores` |
| El broker no responde | `WARN [ALERTA] No se puede conectar con RabbitMQ: ...` |

- **Sin spam**: cada alerta se registra una sola vez, cuando aparece; mientras siga activa no
  se repite. Cuando desaparece se registra la recuperación (`INFO [RECUPERADO] ...`).
- **Broker caído**: se registra la alerta y la aplicación sigue funcionando (el monitor
  nunca deja escapar la excepción).
- Las alertas activas se ven en `GET /api/admin/mensajeria/estado` y destacadas en el panel.

Umbrales en `ms-reportes/src/main/resources/application.yml`:

```yaml
mensajeria:
  monitor:
    habilitado: ${MENSAJERIA_MONITOR_HABILITADO:true}
    intervalo-ms: 30000
    umbral-dlq: 0
    umbral-acumulacion: 100
    min-consumidores: 1
```

### Prefetch y reintentos (recordatorio)

El listener usa `prefetch: 10`: RabbitMQ le entrega hasta 10 mensajes sin confirmar a la vez
por consumidor (buen equilibrio entre rendimiento y reparto si hubiera varias instancias).
Los listeners de trabajo confirman en modo **MANUAL** (ver
[Confirmación manual y una DLQ por cola](#confirmación-manual-y-una-dlq-por-cola)): `basicAck` al
terminar bien, `basicNack(requeue=false)` ante un error no recuperable. Si el error es recuperable se
reintenta **3 veces** dentro del consumidor (backoff 1 s → 2 s) y luego se rechaza con `requeue=false`
(`default-requeue-rejected: false`) → DLX → la DLQ de esa cola, con `reason: rejected`.

### Simular una falla transitoria (perfil `local`)

`SimuladorFalla` es un interruptor en memoria que **solo existe con `APP_PROFILE=local`**
(en `prod` el endpoint responde 404 y el panel oculta el toggle). Activo, el listener de
`reportes.mantenimiento.queue` lanza `Falla simulada: base de datos no disponible` antes de
procesar.

### Guion de demo completo

Requisitos: `docker compose up -d`, ms-reportes, ms-areas y el frontend levantados
(ver [Cómo correrlo local](#cómo-correrlo-local)), sesión iniciada como **Admin**.

1. **Estado sano**: Panel Admin → **Mensajería**. Las colas de trabajo con 1 consumidor,
   todas las DLQ en 0, sin alertas.
2. **Falla transitoria**: activá **Simular falla**. Programá un mantenimiento.
   - Log de ms-reportes: el mismo evento se recibe 3 veces (a los 0 s, 1 s y 3 s), con
     `[REINTENTO] … intento 1/3`, `2/3` y `3/3 … fue el último`, y luego
     `[DLQ] cola=reportes.mantenimiento.queue … reintentos agotados … → DLQ reportes.mantenimiento.queue.dlq`.
   - **Actualizar** → aparece en *Mensajes fallidos (DLQ)*: origen `reportes.mantenimiento.queue`,
     motivo **Rechazado**, routing key `mantenimiento.programado`. Solo esa DLQ suma (en *Estado de colas*
     las demás siguen en 0).
   - Hasta 30 s después, log: `[ALERTA] DLQ reportes.mantenimiento.queue.dlq con 1 mensajes sin procesar`
     (y la alerta destacada en el panel).
   - El reporte sigue `PENDIENTE` (el mantenimiento sí quedó programado: consistencia eventual).
3. **Recuperación**: desactivá **Simular falla** → **Reprocesar todos**.
   - Log: `[DLQ] Reprocesado (tag N) → cola 'reportes.mantenimiento.queue' (exchange por defecto; routing key original 'mantenimiento.programado')`
     y el listener lo procesa.
   - El reporte pasa a `EN_MANTENIMIENTO`, la DLQ queda en 0 y en el siguiente ciclo:
     `[RECUPERADO] DLQ reportes.mantenimiento.queue.dlq sin mensajes pendientes`.
4. **Consumidor caído**: detené ms-reportes. En el panel de RabbitMQ las colas quedan con 0
   consumidores. Al volver a levantarlo, el monitor arranca en limpio. (Para ver la alerta
   `sin consumidores` en el log sin bajar todo ms-reportes, se puede subir `min-consumidores`
   a 2.)
5. **Expiración por TTL**: seguí [Demostrar la expiración en vivo](#demostrar-la-expiración-en-vivo-sin-reiniciar);
   el mensaje aparece con motivo **Expirado (TTL)**.
6. **Purgar**: con mensajes en la DLQ, **Purgar** → confirmar → log
   `[DLQ] Purga: N mensaje(s) eliminado(s)`.

### Prueba contra un broker real (opcional)

`MensajeriaBrokerIT` recorre el ciclo falla → DLQ (con `x-death` real) → reproceso → purga
contra el RabbitMQ de `docker compose`. No corre con `mvn test`; se ejecuta a mano, con
ms-reportes **detenido** (si no, competirían por los mensajes):

```bash
cd ms-reportes && mvn test -Dtest=MensajeriaBrokerIT -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
```

`ConfirmacionManualBrokerIT` (uno en ms-reportes y otro en ms-areas) verifica la
[confirmación manual y las DLQ por cola](#confirmación-manual-y-una-dlq-por-cola) con el broker real:
ACK de lo que sale bien; un único NACK, sin reintentos, ante un error no recuperable; exactamente 3 intentos
antes de la DLQ ante uno recuperable; que nada queda sin ack (al detener los consumidores, las colas de origen
quedan en 0); y que un evento rechazado por dos suscriptores termina en la DLQ de **cada uno** y en ninguna otra.
Con los servicios detenidos y un broker **limpio** (ver la
[migración](#-migración-borrar-las-colas-viejas-antes-de-arrancar)):

```bash
cd ms-reportes && mvn test -Dtest=ConfirmacionManualBrokerIT -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
cd ms-areas    && mvn test -Dtest=ConfirmacionManualBrokerIT -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
```

Para no tocar el broker de desarrollo se puede apuntar a otro con `RABBITMQ_URL`, p. ej. un contenedor
descartable con las mismas políticas (`rabbitmq/definitions.json`):
`docker run -d --name rabbit-it -p 25672:5672 -v <ruta>/rabbitmq/rabbitmq.conf:/etc/rabbitmq/conf.d/20-areasverdes.conf:ro -v <ruta>/rabbitmq/definitions.json:/etc/rabbitmq/definitions.json:ro rabbitmq:4.2-management`
y `RABBITMQ_URL=amqp://guest:guest@localhost:25672/ mvn test -Dtest=… -Drabbit.it=true`.

## Publish/Subscribe

Además del flujo de mantenimientos (DirectExchange, un consumidor por cola según routing key
exacta), los **eventos de reportes** se difunden con un **TOPIC exchange**: ms-reportes publica
una sola vez y cada suscriptor recibe una copia en **su propia cola**, según el patrón de su
binding. El productor no conoce a los suscriptores: agregar uno nuevo es declarar una cola y un
binding, sin tocar ms-reportes.

### Topología

```
   ms-reportes (productor)
     ReporteService ──▶ ReporteEventPublisher ──▶ outbox (misma transacción)
                                              │ OutboxRelay (publisher confirms)
                                              ▼
                        ┌──────────────────────────────────────┐
                        │      reportes.events  (topic)         │
                        └──────────────────────────────────────┘
     binding: reporte.creado.*        binding: reporte.creado.poda   binding: reporte.#
     binding: reporte.resuelto.*               │                           │
                   │                            │                           │
                   ▼                            ▼                           ▼
       ┌───────────────────────┐   ┌───────────────────────┐   ┌──────────────────────────┐
       │ areas.reportes.queue  │   │ cuadrilla.poda.queue  │   │ auditoria.reportes.queue │
       │ (declara ms-areas)    │   │ (declara ms-reportes) │   │ (declara ms-reportes)    │
       └───────────────────────┘   └───────────────────────┘   └──────────────────────────┘
                   │                            │                           │
                   ▼                            ▼                           ▼
       ms-areas: creado → agrega       "[CUADRILLA PODA] Nuevo       "[AUDITORÍA] <routing key>
       el pendiente; resuelto →        reporte #id en <área>"         reporte #id"
       lo quita (idempotente)

   Las 3 colas: durables, x-dead-letter-exchange = areas.mantenimiento.dlx y
   x-dead-letter-routing-key = "<cola>.dlq" → cada una a SU DLQ (cuadrilla.poda.queue.dlq,
   auditoria.reportes.queue.dlq, areas.reportes.queue.dlq), todas visibles en el panel de Mensajería.
```

### Tabla de bindings

| Cola | Binding(s) | Declara | Recibe | Qué hace |
|---|---|---|---|---|
| `areas.reportes.queue` | `reporte.creado.*` y `reporte.resuelto.*` | ms-areas | Reportes nuevos **y** resueltos, cualquier categoría | Agrega / quita el reporte de los pendientes del área |
| `cuadrilla.poda.queue` | `reporte.creado.poda` | ms-reportes | Solo reportes nuevos de **poda** | Log `[CUADRILLA PODA]` |
| `auditoria.reportes.queue` | `reporte.#` | ms-reportes | **Todo** evento de reportes | Log `[AUDITORÍA]` con la routing key |

Una cola puede tener varios bindings: si un mensaje coincide con más de uno, la cola recibe
**una sola** copia. Agregar un binding a una cola existente no cambia sus argumentos (no hay
`PRECONDITION_FAILED`).

| Routing key publicada | areas | cuadrilla poda | auditoría |
|---|:---:|:---:|:---:|
| `reporte.creado.poda` | ✅ | ✅ | ✅ |
| `reporte.creado.basura` | ✅ | — | ✅ |
| `reporte.resuelto.poda` | ✅ | — | ✅ |

**Evento** (`ReporteEvent`, un record propio en `event/` de cada servicio): `reporteId`,
`areaVerdeId`, `areaVerdeNombre`, `categoria`, `estado`, `ciudadanoEmail`, `ocurridoEn`.

| Cuándo | Routing key | Ejemplo |
|---|---|---|
| Se crea un reporte | `reporte.creado.<categoría en minúscula>` | `reporte.creado.poda` |
| Un reporte **pasa** a `RESUELTO` (listener de mantenimientos o `PATCH /api/reportes/{id}/estado`) | `reporte.resuelto.<categoría>` | `reporte.resuelto.basura` |

- Se guarda en el **outbox** con el reporte y se publica tras el commit: si la transacción hace
  rollback no sale nada, y si el broker está caído se envía al volver.
- "Resuelto" se publica en la **transición**: si el mensaje de mantenimiento completado se
  reentrega (el lote es idempotente), los reportes que ya estaban resueltos no se republican.
- Log del productor: `[CONFIRM] Broker confirmó reporte.creado.poda (id outbox-reportes-12)`.
- Cada servicio declara **sus** colas y bindings; ms-areas también declara (de forma idempotente)
  el exchange y el DLX, para que su cola funcione aunque arranque antes que ms-reportes.
- Los consumidores usan el converter JSON con `TypePrecedence.INFERRED`: ignoran el
  `__TypeId__` del productor y deserializan a su propio `ReporteEvent`. ms-areas usa la misma
  política de consumo que ms-reportes (3 intentos y luego DLQ, `prefetch: 10`).

### `*` frente a `#`

Una routing key de topic son **palabras separadas por puntos**. En el binding:

| Comodín | Significa | Ejemplo | Coincide | No coincide |
|---|---|---|---|---|
| `*` | **exactamente una** palabra | `reporte.creado.*` | `reporte.creado.poda`, `reporte.creado.basura` | `reporte.creado`, `reporte.resuelto.poda` |
| `#` | **cero o más** palabras | `reporte.#` | `reporte.creado.poda`, `reporte.resuelto.basura`, `reporte` | `reportes.creado.poda` |
| (ninguno) | coincidencia exacta | `reporte.creado.poda` | solo `reporte.creado.poda` | `reporte.creado.basura` |

Por eso ms-areas, con sus dos bindings de `*`, recibe los reportes nuevos y los resueltos de
cualquier categoría (pero no, por ejemplo, un hipotético `reporte.archivado.poda`), la cuadrilla
recibe solo los nuevos de **poda**, y la auditoría (`#`) recibe **todo**.

### `reportesPendientes` por área

ms-areas no guarda un número que se incrementa: guarda **qué** reportes están pendientes, en la
tabla `reporte_pendiente` (`reporteId` **único** + `areaVerdeId`, entidad `ReportePendiente`).

| Evento | Acción | Si ya estaba aplicado |
|---|---|---|
| `reporte.creado.*` | Inserta el registro | Lo ignora: `[PUB/SUB] Evento duplicado ignorado (reporte #id)` |
| `reporte.resuelto.*` | Elimina el registro | Lo ignora: `[PUB/SUB] Resolución ignorada: el reporte #id no estaba pendiente` |

- `AreaVerde.reportesPendientes` es un `@Formula`: el **conteo** de registros de esa área,
  calculado al leer. Se expone en `GET /api/areas-verdes` (solo lectura) y el Panel Admin lo muestra
  en la columna **Pendientes**. Como no es una columna, ningún `save()` del área puede pisarlo.
- Log cuando cambia: `[PUB/SUB] areas.reportes.queue: área #1 ahora tiene 3 reportes pendientes`.
- Si el área no existe (o el evento viene incompleto), el listener hace `basicNack(requeue=false)` de
  inmediato y el evento termina en `areas.reportes.queue.dlq`.
- El conteo arranca vacío: los reportes de `data.sql` de ms-reportes no generaron eventos, así que
  solo cuentan los creados mientras ms-areas está suscripto.

### Entrega at-least-once y consumidores idempotentes

RabbitMQ garantiza entrega **al menos una vez**, no exactamente una vez. Un mismo mensaje puede
llegar dos veces, por ejemplo si el consumidor procesa el evento pero se cae antes de confirmarlo
(ack): el broker lo reentrega. También lo reentregan los reintentos del listener, y un reproceso
desde la DLQ.

Por eso los consumidores tienen que ser **idempotentes**: aplicar el mismo evento dos veces deja el
mismo resultado que aplicarlo una. Un contador `+1` no lo es (contaría doble). Un registro con
clave única sí: insertar un reporte que ya está, o borrar uno que no está, no cambia nada. La
restricción `UNIQUE` sobre `reporte_id` es la red de seguridad si dos entregas se cruzaran: la
segunda falla al confirmar, se reintenta, y en el reintento el registro ya existe → se ignora.
(Los otros consumidores también lo son: `cambiarEstadoLote` aplica un estado fijo, y la auditoría
y la cuadrilla solo registran.)

### Monitoreo y retención

- Las 3 colas nuevas están en `mensajeria.monitor.colas-trabajo` (`ms-reportes/.../application.yml`):
  aparecen en **Mensajería → Estado de colas** y generan alertas de acumulación o falta de
  consumidores. `areas.reportes.queue` muestra 0 consumidores si ms-areas está apagado.
- Están incluidas en el pattern de la política `retencion-trabajo` (24 h / 10000 mensajes). Si el
  broker ya estaba levantado, ver [Aplicar un cambio de política sin recrear el contenedor](#aplicar-un-cambio-de-política-sin-recrear-el-contenedor).
- Lo que falla en un suscriptor termina en la DLQ de su cola (`cuadrilla.poda.queue.dlq`,
  `auditoria.reportes.queue.dlq`, `areas.reportes.queue.dlq`) y se reprocesa desde el panel: el reproceso vuelve a la cola de `x-death`, así que **solo** reintenta el suscriptor
  que falló (los demás no reciben el evento dos veces).

### Guion de demo

Requisitos: `docker compose up -d`, ms-reportes, ms-areas y el frontend levantados **con este
código** (si ya estaban corriendo, reinicialos: el exchange y las colas nuevas se declaran al
conectarse). Tené a mano los logs de ambos servicios.

1. **Reporte de Poda → reaccionan los 3 suscriptores.** Como Ciudadano, creá un reporte de
   categoría **Poda** en un área.
   - ms-reportes: `[CONFIRM] Broker confirmó reporte.creado.poda (id outbox-reportes-N)`,
     `[CUADRILLA PODA] Nuevo reporte #N en <área>` y `[AUDITORÍA] reporte.creado.poda reporte #N`.
   - ms-areas: `[PUB/SUB] areas.reportes.queue: área #X ahora tiene 1 reportes pendientes`.
   - Panel Admin → tabla de áreas: la columna **Pendientes** de esa área sube.
2. **Reporte de Basura → solo áreas y auditoría.** Creá otro reporte, categoría **Basura**.
   - Aparecen `[AUDITORÍA] reporte.creado.basura ...` y el log de ms-areas.
   - **No** aparece `[CUADRILLA PODA]` (su binding es exacto: `reporte.creado.poda`).
3. **Resolver un reporte → auditoría y áreas.** Como Admin, programá un mantenimiento con el
   reporte de Poda y marcalo **completado** (o cambiá su estado a `RESUELTO`).
   - ms-reportes: `[CONFIRM] Broker confirmó reporte.resuelto.poda (id outbox-reportes-N)` y
     `[AUDITORÍA] reporte.resuelto.poda reporte #N`.
   - ms-areas (binding `reporte.resuelto.*`): `[PUB/SUB] areas.reportes.queue: área #X ahora tiene 1
     reportes pendientes` y la columna **Pendientes** baja.
   - La cuadrilla **no** reacciona (`reporte.creado.poda` no coincide con `resuelto`).
4. **Evento duplicado (idempotencia).** En el panel de RabbitMQ → *Exchanges → reportes.events →
   Publish message*: routing key `reporte.creado.basura`, propiedad `content_type` =
   `application/json` y como payload el evento del reporte de Basura del paso 2 (mismos
   `reporteId` y `areaVerdeId`), p. ej.
   `{"reporteId":N,"areaVerdeId":X,"areaVerdeNombre":"...","categoria":"BASURA","estado":"PENDIENTE"}`.
   - ms-areas: `[PUB/SUB] Evento duplicado ignorado (reporte #N)`; el conteo no cambia.
5. Panel de RabbitMQ → *Exchanges → reportes.events → Bindings*: los 4 bindings (dos de ellos a
   `areas.reportes.queue`).

## Mensajería síncrona (Request/Reply)

Al crear un reporte, ms-reportes necesita **esperar** la respuesta de ms-areas (¿existe el
área?, ¿cómo se llama?) antes de guardar. Esa consulta, que antes era HTTP, ahora viaja por
RabbitMQ con el patrón **Request/Reply (RPC)**: un mensaje de pedido y otro de respuesta,
emparejados por `correlationId`.

### Cómo funciona

```
  ms-reportes (cliente)                         RabbitMQ                          ms-areas (servidor)
  ─────────────────────                         ────────                          ───────────────────
  AreasRpcClient.obtenerArea(1)
    convertSendAndReceiveAsType(...)
    correlationId = d87f7138-…   (UUID propio)
    replyTo       = amq.rabbitmq.reply-to  ──┐
    expiration    = 3000 ms                  │
                                             ▼
                              areas.rpc.exchange (direct)
                                  │ rk: area.consultar
                                  ▼
                              areas.consulta.queue (durable, SIN DLX) ─────▶ ConsultaAreaRpcServer
                                                                              @RabbitListener que RETORNA
                                                                              ConsultaAreaResponse
                                                                                   │
              ◀───── direct reply-to: la respuesta va directo al canal ─────────────┘
                     del cliente, con el MISMO correlationId
    ◀── respuesta en X ms  → AreaVerdeDto (id, nombre)
    ◀── nada en 3000 ms   → null → ServicioNoDisponibleException → 503
```

- **Direct reply-to** (el mecanismo por defecto de Spring AMQP): `replyTo` es la pseudo-cola
  `amq.rabbitmq.reply-to`; el broker entrega la respuesta directamente al canal del cliente, sin
  crear una cola de respuesta por pedido.
- **correlationId**: `AreasRpcClient` pone un UUID por pedido (`RabbitTemplate` con
  `userCorrelationId=true`) y ms-areas lo registra, así que el mismo id aparece en los logs de
  ambos servicios. Spring AMQP lo copia a la respuesta automáticamente.
- **Timeout**: `spring.rabbitmq.template.reply-timeout: 3000ms`. Si no hay respuesta,
  `convertSendAndReceive` devuelve `null` y el cliente lanza `ServicioNoDisponibleException`,
  la misma excepción del cliente HTTP → **503**, el contrato de la API no cambia.
- **Expiración por mensaje** = timeout: si nadie toma el pedido en 3 s, el broker lo descarta.
  ms-areas nunca procesa consultas que el cliente ya abandonó (sin esto, al volver ms-areas
  respondería pedidos viejos que nadie espera).
- **Sin DLX en `areas.consulta.queue`**: en RPC los errores se **responden**. El servidor nunca
  lanza excepciones al broker: un área inexistente responde `existe=false`, y un error interno
  `errorInterno=true` con un `motivo`. Tampoco depende del JWT: es tráfico interno.

**Contrato** (`ConsultaAreaRequest(areaVerdeId)` → `ConsultaAreaResponse`):

| Respuesta de ms-areas | ms-reportes | HTTP |
|---|---|---|
| `existe=true`, `disponibleParaReportes=true` | Crea el reporte con el nombre recibido | 201 |
| `existe=false` | `EntityNotFoundException` | 404 (igual que con HTTP) |
| `errorInterno=true` | `ServicioNoDisponibleException` | 503 |
| sin respuesta en 3 s / broker caído | `ServicioNoDisponibleException` | 503 |
| `existe=true`, `disponibleParaReportes=false` | `AreaNoDisponibleException` | 409 |

> La regla de validación es **la misma que con HTTP**: `GET /api/areas-verdes/{id}` devuelve el
> área en cualquier estado, así que solo se rechaza un área **inexistente**; una `INACTIVA` o
> `EN_MANTENIMIENTO` sigue aceptando reportes (`disponibleParaReportes = existe`). Si se quiere
> endurecer, se cambia en `ConsultaAreaRpcServer.disponibilidad()` y el 409 ya está cableado.

**Elegir el modo** (para comparar): `app.areas.consulta-modo` en `ms-reportes/.../application.yml`
o la variable `AREAS_CONSULTA_MODO`: `rabbit` (por defecto) o `http`. Ambos implementan la
interfaz `ValidadorArea`; `ValidadorAreaConfig` inyecta uno u otro en `ReporteService`. Al
arrancar se registra cuál quedó: `[RPC] Validación de áreas al crear reportes: modo 'rabbit' ...`.

`areas.consulta.queue` está en `mensajeria.monitor.colas-trabajo`: aparece en el panel de
Mensajería y alerta si queda **sin consumidores** (ms-areas caído = las validaciones van a dar
timeout).

### Síncrono vs. asíncrono: cuándo usar cada uno

| | Request/Reply (síncrono) | Eventos (asíncrono) |
|---|---|---|
| **Ejemplo en el proyecto** | Validar el área al crear un reporte | Programar/completar un mantenimiento; eventos de reportes |
| **Acoplamiento temporal** | Alto: el servidor **tiene que estar arriba** en ese momento | Bajo: el consumidor puede estar caído; el mensaje espera en la cola durable |
| **Latencia para el usuario** | La de la consulta (ms) y, si falla, hasta el timeout (3 s) | Respuesta inmediata; el efecto llega después (consistencia eventual) |
| **Si el otro servicio cae** | El pedido falla rápido con 503 (y se descarta por expiración) | No se pierde nada: se procesa al volver (o va a la DLQ si falla) |
| **Usarlo cuando…** | Se necesita la respuesta **para decidir ahora** (validar, consultar un dato) | Se avisa que **algo pasó** y no hace falta esperar el resultado |

RPC sobre RabbitMQ frente a HTTP: mismo acoplamiento temporal (sigue siendo síncrono), pero no
hace falta conocer la URL de ms-areas ni exponerla, los pedidos se reparten solos entre varias
instancias de ms-areas que consuman la misma cola, y el broker descarta lo vencido. A cambio, el
broker pasa a ser una dependencia más del camino síncrono.

### Guion de demo

Requisitos: `docker compose up -d`, ms-reportes y ms-areas **con este código** (si estaban
corriendo, reinicialos: `areas.rpc.exchange` y `areas.consulta.queue` los declara ms-areas al
conectarse) y el frontend. Tené a mano los logs de ambos servicios.

1. **Crear un reporte → mismo `correlationId` en los dos servicios.** Como Ciudadano, creá un reporte.
   - ms-reportes: `[RPC] Consulta área #1 → respuesta en 12 ms (correlationId d87f7138-…)`
   - ms-areas: `[RPC] areas.consulta.queue respondió área #1 (existe=true, disponible=true) correlationId=d87f7138-…`
   - El primer pedido tarda más (conexiones en frío); los siguientes, pocos ms.
2. **ms-areas detenido → 503 tras 3 s.** Abrí el formulario de nuevo reporte y elegí el área
   **antes** de detener ms-areas (la lista de áreas se carga desde ms-areas). Detené ms-areas y
   enviá el formulario.
   - La creación tarda ~3 s y responde **503**: "El servicio de áreas verdes no respondió a tiempo".
   - ms-reportes: `[RPC] Timeout consultando área #1 tras 3000 ms`.
   - Panel de RabbitMQ: el pedido estuvo en `areas.consulta.queue` y desapareció a los 3 s (expiró);
     al volver ms-areas **no** lo procesa.
   - Opcional: con `AREAS_CONSULTA_MODO=http` el mismo escenario también da 503 (por Resilience4j).
3. **Contraste asíncrono: ms-reportes detenido → el mensaje espera.** Volvé a levantar ms-areas y
   detené ms-reportes. Como Admin, **completá un mantenimiento** (lo atiende ms-areas).
   - ms-areas responde enseguida: el mantenimiento queda `COMPLETADO` y el área `ACTIVA`.
   - Panel de RabbitMQ: `reportes.mantenimiento.queue` y `notificaciones.completado.queue` muestran
     1 mensaje cada una, **esperando**.
   - Levantá ms-reportes: procesa los mensajes pendientes (`[RabbitMQ] reportes.mantenimiento.queue
     recibió mantenimiento #N en estado COMPLETADO` y `[NOTIFICACIÓN] ...`) y los reportes pasan a `RESUELTO`.
   - Conclusión: con Request/Reply, un servicio caído es un **error inmediato**; con eventos, es
     solo una **demora**.

### Prueba contra el broker real (opcional)

`AreasRpcBrokerIT` usa el `AreasRpcClient` real contra RabbitMQ. No corre con `mvn test`:

```bash
# con ms-areas levantado: responde el área 1 y rechaza la 9999
cd ms-reportes && mvn test -Dtest='AreasRpcBrokerIT#conMsAreas*' -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
# con ms-areas detenido: timeout y ServicioNoDisponibleException a los ~3 s
cd ms-reportes && mvn test -Dtest='AreasRpcBrokerIT#sinMsAreas*' -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
```

Un test de integración del flujo completo **sin** broker no es viable: direct reply-to necesita un
RabbitMQ real para devolver la respuesta. Sin broker, los tests unitarios cubren el servidor
(`ConsultaAreaRpcServerTest`), el cliente (`AreasRpcClientTest`) y la elección del modo
(`ValidadorAreaConfigTest`).

## Ack del productor y Transactional Outbox

Antes, ms-areas y ms-reportes publicaban sus eventos con un `@TransactionalEventListener(AFTER_COMMIT)`:
si el broker estaba caído en ese instante, el cambio quedaba guardado y **el evento se perdía**.
Ahora se combinan dos mecanismos para que ningún evento se pierda:

- **Ack del productor** (publisher confirms + returns): el broker confirma cada publicación
  (`ack`/`nack`) y devuelve (`return`) la que no llega a ninguna cola.
- **Transactional Outbox**: el evento se guarda en una tabla `outbox_evento` **en la misma
  transacción** que el cambio de datos, y un relay lo publica después hasta que el broker lo confirme.

```
  ms-areas / ms-reportes                                                       RabbitMQ
  ┌───────────────────────── 1 transacción ─────────────────────────┐
  │ MantenimientoService / ReporteService                            │
  │   UPDATE mantenimiento/reporte ...                               │
  │   INSERT outbox_evento (PENDIENTE, exchange, routingKey, JSON)   │
  └────────────────────────────────┬─────────────────────────────────┘
          commit ──▶ dispara el relay (envío inmediato)    + cada 2 s (red de seguridad)
                                   ▼
  OutboxRelay ── send(exchange, rk, mensaje, CorrelationData) ──────────▶ exchange ──▶ cola(s)
       ▲                                                                     │
       │◀── confirm ack ────────────────────────── llegó a ≥1 cola ──────────┤ → ENVIADO
       │◀── return NO_ROUTE + ack ─────────────── ninguna cola coincide ─────┤ → intentos+1, backoff
       │◀── confirm nack ─────────────────────── el broker lo rechazó ──────┤ → intentos+1, backoff
       │    (nada en 5 s) ──────────────────────── timeout del confirm ─────┘ → intentos+1, backoff
       │    sin conexión ───────────────────────── broker caído ───────────── → sigue PENDIENTE (sin contar intento)
       └── tras 10 intentos ──▶ FALLIDO  ("[OUTBOX] Evento #id FALLIDO tras 10 intentos") → "Reintentar fallidos"
```

### Publisher confirms y returns

En los `application.yml` de ambos servicios:

```yaml
spring:
  rabbitmq:
    publisher-confirm-type: correlated   # ack/nack por publicación, asociado a su CorrelationData
    publisher-returns: true              # el broker devuelve lo que no se pudo enrutar…
    template:
      mandatory: true                    # …si se publica con mandatory
```

Cada publicación lleva un `CorrelationData` (id `outbox-areas-<id>` / `outbox-reportes-<id>`) y se registra:

| Evento | Log |
|---|---|
| ack | `[CONFIRM] Broker confirmó mantenimiento.programado (id outbox-areas-12)` |
| nack | `[CONFIRM] Broker RECHAZÓ <routing key> (id ...): <causa>` |
| return | `[RETURN] Mensaje no enrutable areas.mantenimiento.exchange/mantenimiento.programado: NO_ROUTE` |

Un ack **solo** no alcanza: con `mandatory`, RabbitMQ manda el `return` y **después** el `ack` de
un mensaje que no llegó a ninguna cola. El relay marca ENVIADO solo con ack **y sin return**.

**Request/Reply no se ve afectado** (verificado contra el broker): el pedido RPC no lleva
`CorrelationData` (sus confirms se ignoran) y las respuestas de ms-areas las publica el listener
por direct reply-to sin `mandatory`. El reproceso de la DLQ, que publica por el canal crudo con
`waitForConfirmsOrDie`, también sigue funcionando con los canales en modo confirm.

### Outbox

`OutboxEvento` (`outbox_evento`, una tabla por servicio): `id`, `exchange`, `routingKey`,
`payload` (JSON), `estado` (`PENDIENTE` / `ENVIADO` / `FALLIDO`), `intentos`, `ultimoError`,
`creadoEn`, `enviadoEn`, más `tipo` (para el header `__TypeId__`), `agregado` y `proximoIntentoEn`.

| Servicio | Eventos que pasan por el outbox | Agregado |
|---|---|---|
| ms-areas | `mantenimiento.programado`, `mantenimiento.completado` | `mantenimiento:<id>` |
| ms-reportes | `reporte.creado.<cat>`, `reporte.resuelto.<cat>` | `reporte:<id>` |

- **Misma transacción**: `OutboxService.registrar` es `@Transactional(propagation = MANDATORY)`,
  así que solo puede llamarse dentro de la transacción del caso de uso. Rollback = sin evento.
- **Envío inmediato**: al confirmar la transacción se dispara el relay en segundo plano, así que
  en el caso normal el evento sale en milisegundos (medido: ~0,3 s). El ciclo cada
  `outbox.intervalo-ms` (2 s) es la red de seguridad.
- **ENVIADO solo con confirm ack sin return**. Ante nack, return o timeout (5 s): `intentos+1`,
  `ultimoError` y **backoff** (2 s, 4 s, 8 s… hasta 60 s, para que 10 intentos cubran ~6 min y no
  20 s). Tras `outbox.max-intentos` (10) pasa a **FALLIDO**.
- **Broker caído**: no cuenta como intento (el problema no es del evento). Se registra **una vez**
  `[OUTBOX] Broker no disponible …` y, al volver, `[OUTBOX] Conexión con el broker restablecida`.
- **Orden**: en orden de creación, y **por agregado**: un evento no sale mientras haya uno anterior
  del mismo agregado sin enviar (en backoff o FALLIDO). Así un `mantenimiento.completado` nunca
  adelanta a su `programado` (si lo hiciera, ms-reportes dejaría los reportes `EN_MANTENIMIENTO`).
  Los eventos de otros agregados no se bloquean.
- **Limpieza**: los ENVIADO con más de `outbox.retencion-enviados-dias` (7) se borran cada hora.
- El mensaje lleva `messageId = outbox-<servicio>-<id>`, **estable entre reintentos**: un
  consumidor puede usarlo para descartar duplicados.

Configuración (`outbox.*` en ambos `application.yml`): `intervalo-ms`, `timeout-confirm-ms`,
`max-intentos`, `backoff-maximo-ms`, `retencion-enviados-dias`, `alerta-pendientes-ms`.

### Garantía: al menos una vez — ¿quién tolera duplicados?

El outbox garantiza entrega **al menos una vez**: si el ack se pierde (p. ej. timeout del confirm
con el mensaje ya entregado), el evento se reenvía. Revisión de cada consumidor:

| Consumidor | Cola | ¿Tolera un duplicado? |
|---|---|---|
| `MantenimientoEventListener.actualizarReportes` (ms-reportes) | `reportes.mantenimiento.queue` | **Sí**: aplica un estado fijo; "resuelto" solo se republica en la transición. Gracias al orden por agregado, un duplicado de `programado` nunca llega después de su `completado` |
| `ReporteEventListener` (ms-areas) | `areas.reportes.queue` | **Sí**: `reporteId` único en `reporte_pendiente` |
| `MantenimientoEventListener.notificarCiudadanos` (ms-reportes) | `notificaciones.completado.queue` | **No**: un duplicado repite la notificación (hoy es un log; con un envío real de email sería un aviso doble). Mitigación: guardar los `messageId` ya procesados |
| Cuadrilla de poda (ms-reportes) | `cuadrilla.poda.queue` | **No estrictamente**: repite el aviso a la cuadrilla (log) |
| Auditoría (ms-reportes) | `auditoria.reportes.queue` | Registra la línea dos veces; para auditoría es aceptable (el `messageId` permite distinguirlas) |

### Visibilidad y alertas

- `GET /api/admin/outbox` en **cada** servicio (rol Admin): conteo por estado, `pendientesAntiguos`,
  los PENDIENTE/FALLIDO (hasta 50) y los últimos 20 eventos.
  `POST /api/admin/outbox/reintentar-fallidos`: vuelve los FALLIDO a PENDIENTE.
- Panel Admin → **Mensajería → Outbox**: conteos de ambos servicios, tabla de pendientes y fallidos
  (routing key, agregado, intentos, último error) y botón **Reintentar fallidos**. Un servicio que
  no responde aparece como "no disponible".
- Alerta `[ALERTA] Outbox con N eventos pendientes hace más de 1 minuto` (y su `[RECUPERADO]`):
  en ms-reportes la registra `MensajeriaMonitor` (también con el broker caído, que es justo cuando
  se acumula); en ms-areas, `OutboxMonitor` (cada servicio vigila su propia base).

### Guion de demo

Requisitos: ms-areas, ms-reportes y el frontend **con este código**, sesión de Admin y el panel
**Mensajería** abierto.

1. **Broker caído → nada se pierde.**
   ```bash
   docker compose stop rabbit1 rabbit2
   ```
   Programá un mantenimiento desde el Panel Admin.
   - Se guarda **sin error** (el usuario no se entera de que el broker está caído).
   - ms-areas: `[OUTBOX] Evento #N registrado: mantenimiento.programado (mantenimiento:M)` y una
     sola vez `[OUTBOX] Broker no disponible (...); los eventos quedan PENDIENTE ...`.
   - Panel → **Outbox**: `ms-areas · Pendientes 1` y el evento en la tabla. (El panel de colas
     muestra "No hay conexión con RabbitMQ".) Si pasa más de 1 minuto: `[ALERTA] Outbox con 1
     eventos pendientes hace más de 1 minuto`.
2. **Broker de vuelta → se envía solo.**
   ```bash
   docker compose start rabbit1 rabbit2
   ```
   En segundos (ciclo de 2 s, una vez que el broker acepta conexiones):
   - ms-areas: `[OUTBOX] Conexión con el broker restablecida`, `[CONFIRM] Broker confirmó
     mantenimiento.programado (id outbox-areas-N)` y `[OUTBOX] Evento #N ENVIADO`.
   - ms-reportes: `[RabbitMQ] reportes.mantenimiento.queue recibió mantenimiento #M en estado PROGRAMADO`.
   - **Actualizar** en el panel: Outbox en 0 pendientes.
3. **Return → sigue PENDIENTE hasta que haya a dónde enviarlo.**
   - En http://localhost:15672 → *Queues → reportes.mantenimiento.queue → Bindings*: **Unbind** el
     binding `areas.mantenimiento.exchange` / `mantenimiento.programado`.
   - Programá un mantenimiento (en otra área).
   - ms-areas: `[RETURN] Mensaje no enrutable areas.mantenimiento.exchange/mantenimiento.programado: NO_ROUTE`
     y `[OUTBOX] Evento #N sin confirmar (return 312 NO_ROUTE ...); intento 1/10, se reintenta en 2 s`;
     los reintentos siguen con backoff (2 s, 4 s, 8 s…). En el panel, el evento sigue PENDIENTE con el error.
   - Reiniciá ms-reportes: al arrancar vuelve a declarar el binding y en el siguiente reintento:
     `[CONFIRM] Broker confirmó mantenimiento.programado` → ENVIADO, y ms-reportes lo procesa.
   - (Sin `mandatory`, ese mensaje se habría **descartado en silencio** con un ack normal.)

### Prueba contra el broker real (opcional)

Los tres escenarios están automatizados en `OutboxBrokerIT` (ms-areas, sin listeners; programa
mantenimientos sin reportes, así que no altera datos de otros servicios en marcha):

```bash
cd ms-areas && mvn test -Dtest='OutboxBrokerIT#conBroker*' -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
cd ms-areas && mvn test -Dtest='OutboxBrokerIT#returnSinBinding*' -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
# con el broker detenido; arrancarlo cuando el test lo indique:
cd ms-areas && mvn test -Dtest='OutboxBrokerIT#brokerCaido*' -Drabbit.it=true -Dsurefire.failIfNoSpecifiedTests=false
```

`DlqConfirmsBrokerIT` (ms-reportes) verifica el reproceso de la DLQ con los canales en modo confirm.

### Limitaciones

- Con **varias instancias** del mismo servicio, dos relays podrían leer el mismo PENDIENTE y
  publicarlo dos veces (el resultado sigue siendo "al menos una vez"). Para evitarlo habría que
  tomar los eventos con `SELECT … FOR UPDATE SKIP LOCKED` o designar un único relay.
- Un evento **FALLIDO bloquea** los siguientes de su agregado hasta que se lo reintente (a propósito,
  para no desordenarlos). Por eso el panel lo muestra y existe "Reintentar fallidos".

## Microservicio administrador de RabbitMQ

`ms-rabbit-admin` (puerto **8083**, paquete `com.areasverdes.rabbitadmin`) es el
"microservicio administrador" de la EP3: permite **crear y eliminar colas, exchanges y
bindings** de RabbitMQ por REST, sin entrar al panel del broker. No tiene base de datos y
no toca el código de `ms-areas`, `ms-reportes` ni el frontend: solo habla con el broker.

```
Admin (JWT) ──► QueueAdminController / ExchangeAdminController / BindingAdminController
                          │  (solo llaman al servicio; no importan Spring AMQP ni com.rabbitmq)
                          ▼
                 RabbitAdminService ──► AmqpAdmin (RabbitAdmin, AMQP :5672)   crear / eliminar
                          └──────────► HTTP API de gestión (RestClient, :15672) listar / consultar
```

Escribir usa `AmqpAdmin`; leer usa la HTTP API de gestión porque `AmqpAdmin` no sabe listar.
Por eso el plugin `rabbitmq_management` tiene que estar habilitado (la imagen
`rabbitmq:4.2-management` del `docker-compose.yml` ya lo trae).

### Endpoints (solo rol Admin)

Todos con `@PreAuthorize("hasAuthority('ROLE_Admin')")`: sin token → **401**, con rol
Ciudadano → **403**. `GET /api/health` es público (health check del API Gateway).

| Método | Ruta | Éxito | Qué hace |
|---|---|---|---|
| POST | `/api/admin/queues` | **201** + `Location` | Declara una cola (idempotente: si ya existe con los mismos argumentos también responde 201; con argumentos distintos, **409**). Body: `name`, `durable` (def. `true`), `type` (`classic`\|`quorum`, def. `classic`), `deadLetterExchange`, `deadLetterRoutingKey`, `ttlMs`, `maxLength` |
| GET | `/api/admin/queues` | 200 | Lista las colas con mensajes, consumidores y si son `protegida` |
| GET | `/api/admin/queues/{name}` | 200 | Detalle de una cola (404 si no existe) |
| DELETE | `/api/admin/queues/{name}?ifUnused=&ifEmpty=` | **204** | Elimina la cola. `ifUnused=true`: solo si no tiene consumidores; `ifEmpty=true`: solo si está vacía (por defecto ambos `false`) |
| POST | `/api/admin/exchanges` | **201** + `Location` | Declara un exchange. Body: `name`, `type` (`direct`\|`topic`\|`fanout`\|`headers`), `durable` (def. `true`) |
| GET | `/api/admin/exchanges` | 200 | Lista los exchanges (sin el exchange por defecto) |
| DELETE | `/api/admin/exchanges/{name}` | **204** | Elimina el exchange |
| POST | `/api/admin/bindings` | **201** + `Location` | Une una cola a un exchange. Body: `queue`, `exchange`, `routingKey` |
| GET | `/api/admin/bindings?queue=` | 200 | Bindings hacia colas; con `queue`, solo los de esa cola |
| DELETE | `/api/admin/bindings?queue=&exchange=&routingKey=` | **204** | Elimina el binding identificado por esos tres valores |

**`POST /queues` es idempotente, igual que RabbitMQ:** declarar una cola que **ya existe con los
mismos argumentos** (durabilidad, tipo, TTL, dead letter...) responde **201** y no cambia nada;
si ya existe con **argumentos distintos**, el broker la rechaza (`PRECONDITION_FAILED`) y la API
responde **409**. Lo mismo vale para `POST /exchanges`. Crear/borrar exige el nombre exacto; no
hay comodines.

### Validaciones y errores

Los DTOs son `record`s con Bean Validation; el servicio agrega las reglas que dependen del broker.

| Regla | Respuesta |
|---|---|
| `name` obligatorio y con patrón `^[A-Za-z0-9._-]{1,255}$` (también en path variables y query params) | 400 |
| Prefijo `amq.` en el nombre (lo reserva RabbitMQ) | 400 al crear · 409 al eliminar |
| `type` fuera del enum (`classic`/`quorum`, `direct`/`topic`/`fanout`/`headers`); el mensaje lista los valores válidos | 400 |
| `ttlMs` y `maxLength` deben ser mayores que 0 | 400 |
| Cola `quorum` no durable · `deadLetterRoutingKey` sin `deadLetterExchange` | 400 |
| `routingKey` obligatoria si el exchange es `direct` o `topic` (opcional en `fanout`/`headers`) | 400 |
| La cola, el exchange o el binding no existe | 404 |
| Ya existe con otros argumentos (`PRECONDITION_FAILED` del broker) · `ifUnused`/`ifEmpty` no se cumplen | 409 |
| Recurso **protegido** (ver abajo) | 409 |
| RabbitMQ o su API de gestión no responden, o rechazan las credenciales | 503 |

El cuerpo de error es el mismo que en `ms-reportes`: `{ timestamp, status, error, message }`.

### Recursos protegidos

Para no romper la demo, la topología de `ms-areas` y `ms-reportes` **no se puede crear ni
eliminar** por esta API (tampoco los bindings de sus colas). La lista vive en
[`application.yml`](ms-rabbit-admin/src/main/resources/application.yml) bajo
`rabbit-admin.protegidos` (nombres exactos, sin comodines; ningún nombre está en el código):

- `areas.mantenimiento.exchange`, `areas.mantenimiento.dlx`
- `reportes.mantenimiento.queue`, `notificaciones.completado.queue`
- `reportes.events`, `cuadrilla.poda.queue`, `auditoria.reportes.queue`, `areas.reportes.queue`
- `areas.rpc.exchange`, `areas.consulta.queue`
- **una DLQ por cola de trabajo**: `reportes.mantenimiento.queue.dlq`, `notificaciones.completado.queue.dlq`,
  `cuadrilla.poda.queue.dlq`, `auditoria.reportes.queue.dlq`, `areas.reportes.queue.dlq`
  (ver [Confirmación manual y una DLQ por cola](#confirmación-manual-y-una-dlq-por-cola))

La antigua DLQ única `areas.mantenimiento.dlq` ya no es parte de la topología, por eso **dejó de estar
protegida**: si quedó en un broker viejo, esta API puede eliminarla.

Se pueden **consultar** (`protegida: true` en el GET) y se les puede **agregar** bindings desde
una cola propia, p. ej. suscribir `demo.cola` a `reportes.events`; lo que no se puede es borrarlos
ni quitarles sus bindings. Si se suma una cola permanente al sistema, se agrega a esa lista.

### Configuración de ms-rabbit-admin

| Variable | Default | Uso |
|---|---|---|
| `AZURE_ISSUER_URI`, `AZURE_API_CLIENT_ID` | — | Las mismas que en los otros servicios (JWT: firma, issuer, audiencia, expiración) |
| `RABBITMQ_URL` | `amqp://guest:guest@localhost:5672/` | Canal AMQP (`AmqpAdmin`) |
| `RABBITMQ_MGMT_URL` | `http://localhost:15672` | HTTP API de gestión |
| `RABBITMQ_MGMT_USER` / `RABBITMQ_MGMT_PASSWORD` | `guest` / `guest` | Basic auth de la API de gestión (**solo desarrollo local**, ver la nota de abajo) |
| `RABBITMQ_VHOST` | `/` | Virtual host que se administra |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:4200` | Orígenes del navegador que pueden llamar a la API, **separados por comas** (`security.cors.allowed-origins` en el `application.yml`). Un origen que no esté en la lista no recibe `Access-Control-Allow-Origin` y el navegador bloquea la llamada. Vacío = ninguno |
| `SERVER_PORT` | `8083` | Puerto |

Ejemplo para un frontend publicado además del local:
`export CORS_ALLOWED_ORIGINS=https://admin.areasverdes.cl,http://localhost:4200`

> **Credenciales de RabbitMQ — importante.** `guest` / `guest` es solo para **desarrollo local**
> (el broker de `docker compose` y el valor por defecto de `RABBITMQ_MGMT_USER` / `RABBITMQ_MGMT_PASSWORD`
> lo usan así para que todo funcione sin configurar nada). En la **nube (VM de Azure)** hay que
> crear un usuario y una contraseña **propios** en RabbitMQ, definirlos en `RABBITMQ_MGMT_USER` /
> `RABBITMQ_MGMT_PASSWORD` (y en `RABBITMQ_URL` para el canal AMQP), y **no exponer públicamente
> el puerto 15672** (API y panel de gestión): permitirlo solo desde la red interna / la IP del
> microservicio y de los administradores (grupo de seguridad / NSG de la VM). El 5672 (AMQP)
> tampoco debería quedar abierto a Internet. Las credenciales van en variables de entorno, nunca
> en el repositorio.

Cada creación y eliminación queda en el log con el prefijo `[RABBIT-ADMIN]` y el usuario
(`preferred_username` del JWT), p. ej. `[RABBIT-ADMIN] admin@... eliminó la cola 'demo.cola'`.

### Ejemplos con curl

`$TOKEN` es un access token de un usuario con rol **Admin** (el mismo que se usa contra los otros
servicios; en PowerShell usá `curl.exe` y `$env:TOKEN`).

```bash
BASE=http://localhost:8083/api/admin

# Misma convención que el sistema: UNA DLQ por cola ("<cola>.dlq") enlazada al DLX con su nombre como routing key.
# Primero la DLQ de la demo y su binding al DLX (agregar un binding a un exchange protegido sí se puede) → 201
curl -i -X POST $BASE/queues -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"demo.cola.dlq"}'
curl -i -X POST $BASE/bindings -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"queue":"demo.cola.dlq","exchange":"areas.mantenimiento.dlx","routingKey":"demo.cola.dlq"}'

# Cola quorum con dead letter hacia esa DLQ, TTL de 60 s y máximo de 1000 mensajes → 201
curl -i -X POST $BASE/queues -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"demo.cola","type":"quorum","deadLetterExchange":"areas.mantenimiento.dlx","deadLetterRoutingKey":"demo.cola.dlq","ttlMs":60000,"maxLength":1000}'

# Exchange topic → 201
curl -i -X POST $BASE/exchanges -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"demo.eventos","type":"topic","durable":true}'

# Binding (la routingKey es obligatoria en direct/topic) → 201
curl -i -X POST $BASE/bindings -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"queue":"demo.cola","exchange":"demo.eventos","routingKey":"demo.#"}'

curl -s $BASE/queues/demo.cola -H "Authorization: Bearer $TOKEN"          # detalle
curl -s "$BASE/bindings?queue=demo.cola" -H "Authorization: Bearer $TOKEN" # bindings de la cola

# Eliminar: primero el binding, luego la cola y el exchange → 204
curl -i -X DELETE "$BASE/bindings?queue=demo.cola&exchange=demo.eventos&routingKey=demo.%23" -H "Authorization: Bearer $TOKEN"
curl -i -X DELETE "$BASE/queues/demo.cola?ifEmpty=true" -H "Authorization: Bearer $TOKEN"
curl -i -X DELETE $BASE/exchanges/demo.eventos -H "Authorization: Bearer $TOKEN"
curl -i -X DELETE "$BASE/bindings?queue=demo.cola.dlq&exchange=areas.mantenimiento.dlx&routingKey=demo.cola.dlq" -H "Authorization: Bearer $TOKEN"
curl -i -X DELETE $BASE/queues/demo.cola.dlq -H "Authorization: Bearer $TOKEN"

# Recurso protegido → 409 (también lo son las DLQ del sistema, p. ej. reportes.mantenimiento.queue.dlq)
curl -i -X DELETE $BASE/queues/reportes.mantenimiento.queue -H "Authorization: Bearer $TOKEN"
```

(En la URL de un `DELETE` de binding, `#` va como `%23`.)

### Guion de demo: crear cola → binding → publicar → borrar

Con RabbitMQ y `ms-rabbit-admin` levantados, y el panel del broker abierto en
<http://localhost:15672> (`guest` / `guest`) para ver cada paso reflejado en *Queues* y *Exchanges*.
Las estadísticas del panel y de los `GET` (mensajes, consumidores) se refrescan cada ~5 s.

1. **Crear el exchange**: `POST /exchanges` con `demo.eventos` / `topic` → 201. Aparece en *Exchanges*.
2. **Crear la cola**: `POST /queues` con `demo.cola` → 201. Aparece en *Queues* con `Messages = 0`.
3. **Crear el binding**: `POST /bindings` (`demo.cola` ← `demo.eventos`, `demo.#`) → 201.
   `GET /bindings?queue=demo.cola` lo muestra.
4. **Publicar un mensaje** por la API del broker (este microservicio administra, no publica):
   ```bash
   curl -s -u guest:guest -X POST http://localhost:15672/api/exchanges/%2F/demo.eventos/publish \
     -H 'Content-Type: application/json' \
     -d '{"properties":{},"routing_key":"demo.hola","payload":"hola desde la demo","payload_encoding":"string"}'
   # → {"routed":true}   (false si no hubiera binding que coincida)
   ```
   Tras unos segundos, `GET /queues/demo.cola` muestra `messages: 1`. Para leerlo sin consumirlo:
   ```bash
   curl -s -u guest:guest -X POST http://localhost:15672/api/queues/%2F/demo.cola/get \
     -H 'Content-Type: application/json' -d '{"count":1,"ackmode":"ack_requeue_true","encoding":"auto"}'
   ```
5. **Probar la protección**: `DELETE /queues/reportes.mantenimiento.queue` → **409**, y
   `DELETE /queues/demo.cola?ifEmpty=true` → **409** mientras tenga el mensaje (la condición no se cumple).
6. **Variante con el sistema real** (opcional): `POST /bindings` de `demo.cola` a `reportes.events` con
   `reporte.creado.#`; al crear un reporte desde la app, también llega a `demo.cola`.
7. **Borrar**: el binding (204), la cola (204; ahora sí, sin `ifEmpty` o tras vaciarla) y el exchange (204).
   Los tres desaparecen del panel y cada borrado queda en el log con el usuario.

### Tests

```bash
cd ms-rabbit-admin && mvn test
```

No necesitan broker ni Azure: el servicio se prueba con `AmqpAdmin` mockeado y la API de gestión
simulada (`MockRestServiceServer`), los controllers con `MockMvc` (400/404/409/503) y la seguridad
(401 sin token, 403 con rol Ciudadano, 2xx con Admin) con el `JwtDecoder` reemplazado por un mock.
Otros tests verifican que un origen de `security.cors.allowed-origins` recibe
`Access-Control-Allow-Origin` (en peticiones normales y en el preflight) y uno no listado no, y que
`POST /queues` es idempotente con los mismos argumentos y da 409 con argumentos distintos.
Un test adicional verifica que ningún controller importa `org.springframework.amqp` ni `com.rabbitmq`.

## Streaming con Apache Kafka

Kafka **complementa** a RabbitMQ, no lo reemplaza: RabbitMQ sigue resolviendo los comandos
entre servicios (mantenimiento programado/completado → estado de los reportes), el RPC de
consulta de áreas, el Pub/Sub de reportes, la DLQ y su outbox con publisher confirms. Kafka
aporta un **log de eventos particionado, replicado y re-leíble** que varios consumer groups leen
de forma independiente para métricas en tiempo real, analítica histórica y auditoría.

### Por qué Kafka además de RabbitMQ

| | RabbitMQ (ya en el proyecto) | Apache Kafka (esta sección) |
|---|---|---|
| Modelo | Colas de trabajo: el mensaje se **borra** al confirmarse | Log append-only: el mensaje **queda** según la retención y cada grupo lleva su propio offset |
| Para qué se usa aquí | Comandos (`reportes.mantenimiento.queue`), RPC (`areas.consulta.queue`), Pub/Sub con routing keys, DLQ con `x-death` | Streams `areasverdes.reportes.eventos` y `areasverdes.mantenimientos.eventos`, snapshot compactado por área |
| Varios lectores del mismo evento | Una cola por suscriptor + binding | Un **consumer group** por lector, sin copiar el mensaje (`metricas-tiempo-real`, `areas-reportes-sync`, `reportes-auditoria`) |
| Replay | No (salvo republicar) | Sí: reset de offsets (`earliest`, offset, timestamp) dentro de la retención |
| Orden | Por cola | Por **partición**; con key = `areaVerdeId`, orden garantizado por área |
| Escalado del consumo | Competing consumers sobre una cola | Particiones repartidas entre las instancias del grupo (paralelismo máx. = particiones) |
| Enrutamiento | Rico (direct/topic/fanout/headers) | Por tópico + key (el consumidor filtra) |
| Durabilidad en este repo | Colas durables + outbox con confirms | RF 3, `min.insync.replicas` 2, `acks=all`, idempotencia |

Regla usada en el proyecto: **lo que "hay que hacer"** (un comando que cambia estado en otro
servicio, una pregunta con respuesta) va por RabbitMQ; **lo que "pasó"** (hechos que interesan a
varios lectores, que se quieren recontar o reprocesar) va por Kafka. Un mismo cambio de negocio
puede generar ambos mensajes sin que uno dependa del otro.

```mermaid
flowchart LR
  subgraph PROD["Productores"]
    REP["ms-reportes<br/>ReporteService → ReporteKafkaEventRelay (AFTER_COMMIT) → ReporteKafkaProducer"]
    ARE["ms-areas<br/>MantenimientoService → MantenimientoKafkaProducer → kafka_outbox_evento → KafkaOutboxRelay"]
    SIM["ms-metricas<br/>SimuladorEventosService (origen=simulador, áreas 9001-9005)"]
    SNP["ms-metricas<br/>SnapshotMetricasPublisher"]
  end
  subgraph K["Clúster Kafka: 3 brokers, RF 3, min.insync.replicas 2"]
    T1[("areasverdes.reportes.eventos<br/>6 particiones, 7 días")]
    T2[("areasverdes.mantenimientos.eventos<br/>3 particiones, 30 días")]
    T3[("areasverdes.metricas.area<br/>3 particiones, compact")]
    D1[("areasverdes.reportes.eventos.DLT<br/>6 particiones, 14 días")]
    D2[("areasverdes.mantenimientos.eventos.DLT<br/>3 particiones, 14 días")]
  end
  REP -->|"key=areaVerdeId"| T1
  SIM --> T1
  SIM --> T2
  ARE -->|"key=areaVerdeId"| T2
  SNP -->|"key=areaVerdeId"| T3
  T1 -->|"grupo areas-reportes-sync"| GA["ms-areas<br/>ReporteKafkaListener → EstadisticaAreaService"]
  T1 -->|"grupo metricas-tiempo-real"| GM["ms-metricas<br/>ReporteEventosListener / MantenimientoEventosListener → MetricasService"]
  T2 -->|"grupo metricas-tiempo-real"| GM
  T2 -->|"grupo reportes-auditoria"| GR["ms-reportes<br/>MantenimientoKafkaListener → AuditoriaMantenimientoService"]
  T3 -->|"sin grupo: lee todo"| TS["ms-metricas<br/>TablaSnapshotsMetricas"]
  GA -.->|"error no reintentable o reintentos agotados"| D1
  GM -.-> D1
  GM -.-> D2
  GR -.-> D2
  D1 -->|"grupo areas-dlt"| DLA["ms-areas ReporteDltListener"]
  D2 -->|"grupo reportes-dlt"| DLR["ms-reportes MantenimientoDltListener"]
  D1 -->|"grupo metricas-dlt"| DLM["ms-metricas DltListener"]
  D2 -->|"grupo metricas-dlt"| DLM
  GM --> SSE["MetricasStreamService<br/>GET /api/metricas/stream (SSE)"]
  SSE --> FE1["Frontend /admin/metricas"]
  FE2["Frontend /admin/kafka"] --> KA["ms-kafka-admin :8085<br/>AdminClient"]
  KA --> K
  UI["Kafka UI :8090<br/>(solo lectura)"] --> K
  ARE <-->|"comandos, RPC, Pub/Sub (RabbitMQ, sin cambios)"| REP
```

| Pieza | Dónde |
|---|---|
| Clúster local | [`docker-compose-kafka.yml`](docker-compose-kafka.yml) |
| Creación/verificación de tópicos | [`scripts/kafka/crear-topicos.sh`](scripts/kafka/crear-topicos.sh) (servicio `kafka-init`) y beans `NewTopic`: `KafkaAdmin.NewTopics` (`topicosAreasVerdes`) en el `KafkaConfig` de ms-areas, `KafkaConfig.TopicosConfig` en ms-reportes y [`KafkaTopicosConfig`](ms-metricas/src/main/java/com/areasverdes/metricas/config/KafkaTopicosConfig.java) en ms-metricas |
| Nombres de tópicos y grupos | `KafkaTopics` en [ms-areas](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/KafkaTopics.java) y [ms-reportes](ms-reportes/src/main/java/com/areasverdes/reportes/messaging/kafka/KafkaTopics.java); [`KafkaTopicos`](ms-metricas/src/main/java/com/areasverdes/metricas/config/KafkaTopicos.java) en ms-metricas |
| Config de clientes y errores | [`ms-areas/.../config/KafkaConfig.java`](ms-areas/src/main/java/com/areasverdes/areas/config/KafkaConfig.java), [`ms-reportes/.../config/KafkaConfig.java`](ms-reportes/src/main/java/com/areasverdes/reportes/config/KafkaConfig.java), [`ms-metricas/.../config/KafkaConfig.java`](ms-metricas/src/main/java/com/areasverdes/metricas/config/KafkaConfig.java) + `spring.kafka` de cada `application.yml` |
| Administración | [`ms-kafka-admin`](ms-kafka-admin/src/main/java/com/areasverdes/kafkaadmin/service/KafkaAdminService.java) |
| Paneles | [`metricas-tiempo-real.component.ts`](frontend/src/app/features/admin/metricas-tiempo-real/metricas-tiempo-real.component.ts), [`kafka-panel.component.ts`](frontend/src/app/features/admin/kafka-panel/kafka-panel.component.ts) |

### Infraestructura: ZooKeeper + 3 brokers

[`docker-compose-kafka.yml`](docker-compose-kafka.yml) levanta, con imágenes `confluentinc/cp-kafka:7.5.0`
y `cp-zookeeper:7.5.0`:

| Contenedor | Rol | Puerto en el host |
|---|---|---|
| `areasverdes-zookeeper` | Coordinación del clúster (metadata, elección de controller) | ninguno (solo red docker) |
| `areasverdes-kafka-1` / `-2` / `-3` | Brokers 1, 2 y 3 (`KAFKA_BROKER_ID`) con volumen propio | `127.0.0.1:9092` / `9093` / `9094` |
| `areasverdes-kafka-init` | One-shot: corre `scripts/kafka/crear-topicos.sh` cuando los 3 brokers están `healthy` | — |
| `areasverdes-kafka-ui` | Kafka UI (`provectuslabs/kafka-ui:v0.7.2`) | `127.0.0.1:8090` |

- **Listeners.** Cada broker tiene dos: `PLAINTEXT://kafka-N:29092` (interno: tráfico entre brokers,
  `kafka-init` y Kafka UI, `KAFKA_INTER_BROKER_LISTENER_NAME=PLAINTEXT`) y
  `PLAINTEXT_HOST://localhost:909X` (anunciado como `localhost` para los microservicios que corren
  en la máquina anfitriona). Así un cliente del host recibe direcciones que puede resolver.
- **Replicación.** `KAFKA_DEFAULT_REPLICATION_FACTOR=3` y `KAFKA_MIN_INSYNC_REPLICAS=2`: con
  `acks=all`, una escritura se confirma solo cuando está en 2 de las 3 réplicas, así el clúster
  **tolera la caída de 1 broker sin perder ni rechazar escrituras**. Con 2 caídos, el productor
  recibe `NotEnoughReplicas` en vez de confirmar algo que podría perderse. Los tópicos internos
  también van con RF 3 (`KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR`, `KAFKA_TRANSACTION_STATE_LOG_*`).
- **Seguridad del dato.** `KAFKA_UNCLEAN_LEADER_ELECTION_ENABLE=false` (nunca se elige líder a una
  réplica desactualizada) y `KAFKA_AUTO_CREATE_TOPICS_ENABLE=false` (un typo en el nombre de un
  tópico falla en vez de crear un tópico con 1 partición).
- **`kafka-init` es obligatorio.** Crea los 5 tópicos del contrato con `--if-not-exists`, re-aplica
  sus configs dinámicas con `kafka-configs --alter` (corrige deriva) y verifica particiones y RF:
  si difieren termina con **exit 2** (`ESTRICTO=1`). Verificación:
  `docker compose -f docker-compose-kafka.yml ps -a kafka-init` → `Exited (0)`.
- **Kafka UI** en <http://localhost:8090>, **solo lectura por defecto**
  (`KAFKA_CLUSTERS_0_READONLY: ${KAFKA_UI_READONLY:-true}`): crear/borrar tópicos o resetear offsets
  se hace por ms-kafka-admin (JWT, rol Admin) o con los scripts. Para una demo local con escritura:
  `KAFKA_UI_READONLY=false docker compose -f docker-compose-kafka.yml up -d kafka-ui`.
- **Puertos solo en loopback.** Todos los `ports` publican en `127.0.0.1` (ni Kafka ni la UI tienen
  autenticación en este entorno local) y ZooKeeper no publica ningún puerto.

```bash
docker compose -f docker-compose-kafka.yml up -d
docker compose -f docker-compose-kafka.yml ps -a            # brokers healthy, kafka-init Exited (0)
docker exec areasverdes-kafka-1 bash /scripts/describir.sh  # tópicos, ISR, grupos y lag
```

### Tópicos, particiones y retención

| Tópico | Part. | RF | `min.insync.replicas` | `cleanup.policy` | Retención | Key | Productor(es) |
|---|---|---|---|---|---|---|---|
| `areasverdes.reportes.eventos` | **6** | 3 | 2 | `delete` | 7 días (`604800000`) | `areaVerdeId` | ms-reportes, simulador de ms-metricas |
| `areasverdes.mantenimientos.eventos` | **3** | 3 | 2 | `delete` | 30 días (`2592000000`) | `areaVerdeId` | ms-areas (outbox), simulador |
| `areasverdes.metricas.area` | **3** | 3 | 2 | `compact` | último valor por key (`min.cleanable.dirty.ratio=0.1`, `segment.ms=3600000`, `delete.retention.ms=86400000`) | `areaVerdeId` | ms-metricas (`SnapshotMetricasPublisher`) |
| `areasverdes.reportes.eventos.DLT` | 6 | 3 | 2 | `delete` | 14 días (`1209600000`) | key original | `DeadLetterPublishingRecoverer` |
| `areasverdes.mantenimientos.eventos.DLT` | 3 | 3 | 2 | `delete` | 14 días (`1209600000`) | key original | `DeadLetterPublishingRecoverer` |

Justificación por flujo:

- **Reportes (6 particiones, 7 días).** Es el flujo de mayor volumen (cada reporte genera un
  `REPORTE_CREADO` y varios `REPORTE_ESTADO_CAMBIADO`, más el simulador). 6 particiones permiten hasta
  6 consumidores en paralelo por grupo: ms-metricas usa `concurrency 3` y se puede escalar a 2
  instancias (3 + 3 = 6) sin consumidores ociosos. 7 días bastan para reprocesar desde el inicio
  (replay de métricas o de la estadística de ms-areas) sin acumular disco.
- **Mantenimientos (3 particiones, 30 días).** Mucho menos volumen (un evento por transición
  PROGRAMADO / EN_CURSO / COMPLETADO); 3 particiones = 1 por broker. 30 días porque es el **log de
  auditoría** que lee `reportes-auditoria` y que se puede volver a recorrer.
- **Métricas por área (compact).** No es un historial sino una **tabla**: Kafka conserva solo el
  último snapshot por `areaVerdeId`, así una instancia nueva de ms-metricas reconstruye el estado
  leyendo el tópico desde el principio. `min.cleanable.dirty.ratio=0.1` compacta pronto,
  `segment.ms=1 h` cierra segmentos para que el compactador actúe (el segmento activo nunca se
  compacta) y `delete.retention.ms=1 día` mantiene visibles los tombstones.
- **Key = `areaVerdeId` en todos.** Todos los eventos de un área caen en la misma partición y se
  consumen **en orden** (creado → en mantenimiento → resuelto). Por eso ms-kafka-admin no permite
  ampliar las particiones de estos tópicos: cambiaría el mapeo área → partición.
- **RF 3 / `min.insync.replicas` 2.** Tolerancia a 1 broker caído sin perder escrituras confirmadas.
  En los tests (broker embebido) se usa `app.kafka.topicos.replicas=1` y `min-isr=1`.
- **DLT con las mismas particiones que su origen.** `DeadLetterPublishingRecoverer` publica en
  `<tópico>.DLT` **en la misma partición** del mensaje fallido (destino
  `new TopicPartition(registro.topic() + ".DLT", registro.partition())`), así que la partición tiene
  que existir. 14 días es la ventana para inspeccionar y, si corresponde, reinyectar.

Los tópicos se declaran en **dos** lugares coherentes: `kafka-init` (con verificación de deriva) y
los `NewTopic` de cada servicio (`KafkaAdmin` no modifica los existentes). La especificación también
está en `kafka-admin.plataforma` de [`ms-kafka-admin/.../application.yml`](ms-kafka-admin/src/main/resources/application.yml),
que usa `GET /api/kafka/topics/plataforma/verificacion` para comparar el clúster real con el contrato.

### Contrato de eventos

Cada servicio tiene su **propia copia** del record (no se comparten clases Java). Viajan como
**JSON sin headers de tipo** (`spring.json.add.type.headers: false` en el productor,
`spring.json.use.type.headers: false` + `spring.json.value.default.type` en el consumidor), con
`Instant` en ISO-8601 y `LocalDate` como `yyyy-MM-dd`, y los consumidores toleran campos nuevos
(`@JsonIgnoreProperties(ignoreUnknown = true)` / `FAIL_ON_UNKNOWN_PROPERTIES` deshabilitado).

**`ReporteKafkaEvent`** → `areasverdes.reportes.eventos` (lo arma `ReporteKafkaEvent.creado` /
`estadoCambiado` en [ms-reportes](ms-reportes/src/main/java/com/areasverdes/reportes/messaging/kafka/ReporteKafkaEvent.java)):

| Campo | Tipo | Regla de validación (consumidores) |
|---|---|---|
| `eventId` | String (UUID) | `@NotBlank`; clave de idempotencia |
| `tipo` | String | `REPORTE_CREADO` \| `REPORTE_ESTADO_CAMBIADO` |
| `occurredAt` | Instant ISO-8601 | `@NotNull` |
| `schemaVersion` | int | solo `1` (`@Min(1) @Max(1)`) |
| `origen` | String | `ms-reportes` o `simulador` |
| `reporteId` | Long | `@NotNull` |
| `areaVerdeId` | Long | `@NotNull`; es también la **key** |
| `areaNombre` | String | opcional (snapshot) |
| `categoria` | String | `BASURA` \| `PODA` \| `ILUMINACION` \| `JUEGOS_DANADOS` \| `OTRO` (o null) |
| `estadoAnterior` | String | `PENDIENTE` \| `EN_REVISION` \| `EN_MANTENIMIENTO` \| `RESUELTO`; null en `REPORTE_CREADO` |
| `estadoNuevo` | String | `@NotBlank` + mismos estados |

```json
{"eventId":"5b0c…","tipo":"REPORTE_CREADO","occurredAt":"2026-11-07T14:03:11.204Z","schemaVersion":1,
 "origen":"ms-reportes","reporteId":12,"areaVerdeId":2,"areaNombre":"Parque Forestal",
 "categoria":"PODA","estadoAnterior":null,"estadoNuevo":"PENDIENTE"}
```

**`MantenimientoKafkaEvent`** → `areasverdes.mantenimientos.eventos` (lo arma
`MantenimientoKafkaEvent.de` en [ms-areas](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/MantenimientoKafkaEvent.java);
es **distinto** de `MantenimientoEvent`, el mensaje de RabbitMQ):

| Campo | Tipo | Regla |
|---|---|---|
| `eventId` | String (UUID) | `@NotBlank` (máx. 64 en ms-reportes) |
| `tipo` | String | `MANTENIMIENTO_PROGRAMADO` \| `MANTENIMIENTO_INICIADO` \| `MANTENIMIENTO_COMPLETADO` |
| `occurredAt` | Instant | `@NotNull` |
| `schemaVersion` | int | `1` |
| `origen` | String | `ms-areas` o `simulador` |
| `mantenimientoId`, `areaVerdeId` | Long | `@NotNull` (`areaVerdeId` = key) |
| `areaNombre`, `responsable` | String | opcionales |
| `fechaProgramada` | LocalDate `yyyy-MM-dd` | opcional |
| `reporteIds` | List&lt;Long&gt; | `@NotNull` en el productor; máx. 100 en ms-reportes (`MAX_REPORTE_IDS`) |

**`MetricasAreaSnapshot`** → `areasverdes.metricas.area` (tópico compactado,
[ms-metricas](ms-metricas/src/main/java/com/areasverdes/metricas/dto/MetricasAreaSnapshot.java)):
`areaVerdeId`, `areaNombre`, `reportesTotales`, `reportesPorEstado` (mapa), `reportesPorCategoria`
(mapa), `mantenimientosEnCurso`, `mantenimientosCompletados`, `tiempoPromedioResolucionSegundos`,
`actualizadoEn`.

**Validación en los dos extremos.** El productor valida con `jakarta.validation` antes de enviar y
**no publica** un evento inválido (`MantenimientoKafkaProducer.encolar`, `ReporteKafkaProducer.publicar`:
se registra en el log y no se revierte la operación de negocio). Cada consumidor vuelve a validar su
copia (`ReporteKafkaListener.validar`, `MantenimientoKafkaListener`, [`ValidadorEventos`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/ValidadorEventos.java)):
un evento fuera de contrato lanza `ConstraintViolationException`, que es no reintentable y va al DLT.

### Configuración del cliente

Definida en `spring.kafka` de cada `application.yml` ([ms-areas](ms-areas/src/main/resources/application.yml),
[ms-reportes](ms-reportes/src/main/resources/application.yml), [ms-metricas](ms-metricas/src/main/resources/application.yml)).

**Productor**

| Propiedad | Valor | Por qué |
|---|---|---|
| `acks` | `all` | El líder confirma solo cuando todas las réplicas in-sync (≥ 2) tienen el registro |
| `enable.idempotence` | `true` | Los reintentos del cliente no duplican ni desordenan dentro de la partición |
| `max.in.flight.requests.per.connection` | `5` | Máximo compatible con idempotencia conservando el orden |
| `retries` / `delivery.timeout.ms` | `10` / `120000` | Reintenta fallos transitorios (cambio de líder) hasta 2 min |
| `request.timeout.ms` | `30000` | Espera por respuesta del broker |
| `linger.ms` / `batch-size` | `10` / `32768` | Agrupa envíos (mejor throughput con el simulador) con 10 ms de latencia extra como máximo |
| `compression-type` | `lz4` | JSON comprime bien; lz4 es barato en CPU |
| `max.block.ms` | `10000` (ms-areas), `2000` (ms-reportes); `KAFKA_MAX_BLOCK_MS` | Tope de espera de metadata con el clúster caído; corre en un hilo propio, nunca en el HTTP |
| key / value | `StringSerializer` / `JsonSerializer` (sin headers de tipo) | Key = `areaVerdeId` como texto; los paquetes Java difieren entre servicios |

**Consumidor y listener**

| Propiedad | Valor | Por qué |
|---|---|---|
| `enable-auto-commit` + `listener.ack-mode` | `false` + `record` | **Commit manual por registro** tras procesarlo con éxito: at-least-once, sin perder mensajes si el proceso cae a mitad de un lote |
| `auto-offset-reset` | `earliest` | Un grupo nuevo procesa todo lo retenido (permite el replay) |
| `isolation.level` | `read_committed` | No lee registros de transacciones abortadas (hoy ningún productor es transaccional; queda preparado) |
| `partition.assignment.strategy` | `CooperativeStickyAssignor` | Rebalanceo incremental: al sumar/quitar una instancia solo se mueven las particiones necesarias, las demás siguen consumiendo |
| `session.timeout.ms` / `heartbeat.interval.ms` | `45000` / `3000` | Detecta una instancia caída en ≤ 45 s sin falsos positivos por pausas de GC |
| `max.poll.interval.ms` / `max-poll-records` | `300000` / `100` | Lotes acotados: procesar 100 registros nunca se acerca a los 5 min que expulsarían al consumidor |
| value deserializer | `ErrorHandlingDeserializer` → `JsonDeserializer` con `spring.json.value.default.type` local y `trusted.packages: com.areasverdes.*` | Un JSON roto no tumba el listener: se convierte en `DeserializationException` y va al DLT |
| `listener.concurrency` | `2` (ms-areas, ms-reportes), `3` en ms-metricas (`app.kafka.consumidor.concurrencia` / `KAFKA_CONCURRENCIA`, en cada `@KafkaListener`) | Hilos consumidores por listener en cada instancia |
| `missing-topics-fatal` | `false` | El servicio arranca aunque los tópicos se estén creando |

### Productores: cuándo publica cada servicio

| Servicio | Tópico | Cuándo | Cómo |
|---|---|---|---|
| ms-reportes | `areasverdes.reportes.eventos` | Al crear un reporte (`REPORTE_CREADO`) y en cada cambio de estado, incluido el lote que dispara el consumidor RabbitMQ (`REPORTE_ESTADO_CAMBIADO`) | `ReporteService` publica un `ApplicationEvent` en su transacción → [`ReporteKafkaEventRelay`](ms-reportes/src/main/java/com/areasverdes/reportes/messaging/kafka/ReporteKafkaEventRelay.java) (`@TransactionalEventListener(phase = AFTER_COMMIT)`) lo encola en un hilo propio → [`ReporteKafkaProducer`](ms-reportes/src/main/java/com/areasverdes/reportes/messaging/kafka/ReporteKafkaProducer.java) |
| ms-areas | `areasverdes.mantenimientos.eventos` | Al programar (`MANTENIMIENTO_PROGRAMADO`), pasar a `EN_CURSO` (`MANTENIMIENTO_INICIADO`) y completar (`MANTENIMIENTO_COMPLETADO`) | `MantenimientoService` publica el evento → [`MantenimientoKafkaProducer`](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/MantenimientoKafkaProducer.java) lo guarda en `kafka_outbox_evento` **en la misma transacción** → `afterCommit` pide una pasada a [`KafkaOutboxRelay`](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/KafkaOutboxRelay.java) |
| ms-metricas | ambos tópicos de eventos | Solo a pedido del Admin (simulador) | [`SimuladorEventosService`](ms-metricas/src/main/java/com/areasverdes/metricas/simulador/SimuladorEventosService.java): ticks de 100 ms, `origen = "simulador"`, áreas 9001-9005 |
| ms-metricas | `areasverdes.metricas.area` | Cada 5 s por área cambiada (debounce) y en el acto al ceder una partición | [`SnapshotMetricasPublisher`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/SnapshotMetricasPublisher.java) |

- **AFTER_COMMIT.** Ningún evento sale si la transacción hace rollback: no se publica un reporte o
  mantenimiento que no existe en la base de datos.
- **Outbox de Kafka en ms-areas** (independiente del outbox de RabbitMQ). El relay corre en su
  propio hilo (`kafka-outbox-relay`), publica con key = `areaVerdeId`, **borra la fila solo con el
  ack de Kafka** (`acks=all`) y ante un fallo reintenta con backoff 2 s, 4 s, 8 s… hasta
  `app.kafka.outbox.backoff-maximo-ms` (60 s), sin descartar: es el stream de auditoría. No publica un
  evento si hay uno anterior de la **misma área** pendiente (orden por key). Si el proceso muere entre
  el ack y el borrado, el evento se reenvía con el mismo `eventId` y el consumidor lo deduplica.
- **Relay asíncrono en ms-reportes** (best effort, documentado en `ReporteKafkaProducer`). Un único
  hilo `kafka-pub-N` con cola acotada (`app.kafka.productor.capacidad-cola: 1000`) conserva el orden.
  Si `send()` falla de forma síncrona (metadata con el clúster caído), se abre un circuito corto
  (`app.kafka.productor.pausa-tras-fallo-ms: 10000`) para no bloquear `max.block.ms` por cada evento.
  Los resultados se cuentan en el contador Micrometer `areasverdes.kafka.publicacion`
  (`resultado = enviado | fallido | descartado`). Se eligió así porque el stream es analítico: el
  hecho de negocio está en la BD y RabbitMQ lo entrega con su propio outbox.
- **Sin interferir con RabbitMQ.** Ninguna clase de Kafka toca `RabbitMQConfig`, `OutboxRelay` ni los
  listeners AMQP: el envío a Kafka nunca corre en el hilo HTTP ni en el del consumidor RabbitMQ, y un
  Kafka caído no cambia la respuesta HTTP ni el ack de RabbitMQ.

### Consumer groups

| Grupo | Servicio | Tópico(s) | Listener | Responsabilidad | Hilos |
|---|---|---|---|---|---|
| `areas-reportes-sync` | ms-areas | `areasverdes.reportes.eventos` | [`ReporteKafkaListener`](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/ReporteKafkaListener.java) | Estadística histórica por área (`estadistica_area`) vía [`EstadisticaAreaService`](ms-areas/src/main/java/com/areasverdes/areas/service/EstadisticaAreaService.java); no toca `reportesPendientes` (eso sigue en RabbitMQ) | 2 |
| `areas-dlt` | ms-areas | `areasverdes.reportes.eventos.DLT` | [`ReporteDltListener`](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/ReporteDltListener.java) | Registra el mensaje fallido y su causa (headers del recoverer) | 1 |
| `reportes-auditoria` | ms-reportes | `areasverdes.mantenimientos.eventos` | [`MantenimientoKafkaListener`](ms-reportes/src/main/java/com/areasverdes/reportes/messaging/kafka/MantenimientoKafkaListener.java) | Auditoría de mantenimientos (`auditoria_mantenimiento`) vía [`AuditoriaMantenimientoService`](ms-reportes/src/main/java/com/areasverdes/reportes/auditoria/AuditoriaMantenimientoService.java); no toca el estado de los reportes (eso sigue en RabbitMQ) | 2 |
| `reportes-dlt` | ms-reportes | `areasverdes.mantenimientos.eventos.DLT` | [`MantenimientoDltListener`](ms-reportes/src/main/java/com/areasverdes/reportes/messaging/kafka/MantenimientoDltListener.java) | Registra mensaje muerto + causa | 1 |
| `metricas-tiempo-real` | ms-metricas | reportes **y** mantenimientos | [`ReporteEventosListener`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/ReporteEventosListener.java), [`MantenimientoEventosListener`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/MantenimientoEventosListener.java) | Métricas en memoria, SSE y snapshot compactado | 3 + 3 por instancia |
| `metricas-dlt` | ms-metricas | ambos `.DLT` | [`DltListener`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/DltListener.java) | Contadores y últimos mensajes DLT del panel, por grupo de origen | 1 |

El tópico compactado `areasverdes.metricas.area` lo lee [`TablaSnapshotsMetricas`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/TablaSnapshotsMetricas.java)
**sin consumer group**: se asigna todas las particiones, lee desde el principio y no confirma
offsets, porque cada instancia necesita la tabla completa.

- **Mismo tópico, grupos distintos = cada grupo recibe todos los mensajes.**
  `areasverdes.reportes.eventos` lo leen `areas-reportes-sync` y `metricas-tiempo-real`, cada uno con
  sus propios offsets y su propio lag; que uno se atrase o se resetee no afecta al otro. Es el
  equivalente a "una cola por suscriptor" de RabbitMQ, pero sin copiar el mensaje.
- **Varias instancias del mismo grupo = se reparten las particiones.** Dos instancias de ms-metricas
  (8084 y 8094) entran a `metricas-tiempo-real` y el `CooperativeStickyAssignor` les reparte las 6
  particiones de reportes; cada mensaje lo procesa **una sola** de ellas.
- **Particiones = paralelismo máximo.** En un grupo, cada partición la consume a lo sumo un miembro.
  Con 2 instancias × (3 + 3) hilos, el grupo tiene 12 miembros: los 6 de reportes toman 1 partición
  cada uno y en mantenimientos (3 particiones) quedan 3 miembros ociosos de reserva. Más de 6
  consumidores de reportes no aumenta el throughput.
- **Propiedad de áreas.** Como la partición de un área es fija, [`AsignacionParticiones`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/AsignacionParticiones.java)
  (un `ConsumerRebalanceListener`) calcula con el mismo murmur2 del particionador qué áreas son de esta
  instancia: al recibir una partición siembra la parte con el último snapshot; al cederla publica su
  snapshot en el acto (`SnapshotMetricasPublisher.publicarAhora`); al perderla solo la descarta.

### Manejo de errores

```
registro ─► ErrorHandlingDeserializer ─► listener: validar (jakarta.validation) ─► servicio (idempotente)
                 │ JSON roto                     │ fuera de contrato                │ error transitorio
                 ▼                               ▼                                  ▼
       DeserializationException       ConstraintViolationException       DefaultErrorHandler:
                 └──────── no reintentables ─────┘                       ExponentialBackOff 1 s ×2, máx. 3
                                   │                                     (1 s, 2 s, 4 s) y luego…
                                   ▼                                                │
          DeadLetterPublishingRecoverer ─► <tópico>.DLT (MISMA partición) ◄─────────┘
                                   │  headers kafka_dlt-original-topic/-partition/-offset,
                                   ▼  kafka_dlt-exception-fqcn/-message, kafka_dlt-original-consumer-group
               listeners de DLT (areas-dlt, reportes-dlt, metricas-dlt): log + panel, sin reprocesar
```

- **`ErrorHandlingDeserializer`.** Envuelve al `JsonDeserializer`: un payload ilegible no deja al
  contenedor en un bucle de errores de `poll()`; llega al error handler como
  `DeserializationException` y el recoverer publica los **bytes originales** en el DLT (por eso los
  templates de DLT usan `DelegatingByTypeSerializer` con `ByteArraySerializer` para `byte[]`).
- **No reintentables** (`addNotRetryableExceptions`): `ValidationException` (incluye
  `ConstraintViolationException`), `DeserializationException`, `MessageConversionException`,
  `ConversionException`, `IllegalArgumentException` (y `EventoInvalidoException` en ms-metricas). Un
  payload malo no se arregla reintentando: va **directo** al DLT.
- **Backoff exponencial** para el resto (BD momentáneamente no disponible, etc.):
  `app.kafka.reintentos.intervalo-inicial-ms: 1000`, `multiplicador: 2.0`, `maximo: 3`; agotados, DLT.
  Mientras se reintenta, la partición queda detenida en ese offset (no se adelantan mensajes del
  área), y los demás hilos siguen.
- **Listeners de DLT.** Leen el valor como `String` (puede no ser JSON) con una factory propia sin
  recoverer (no hay "DLT del DLT") y registran origen, partición, offset y excepción. El DLT es para
  diagnóstico: no se reprocesa automáticamente.
- **MDC.** Cada registro pone en el MDC tópico, partición, offset, key y `eventId`
  (`KafkaMdc` en ms-reportes, [`ContextoMdc`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/ContextoMdc.java)
  en ms-metricas, `MDC.put` en los listeners de ms-areas) y ms-metricas lo imprime en su patrón de log
  (`%5p [%X{kafkaTopico:-}-%X{kafkaParticion:-}@%X{kafkaOffset:-} eventId=%X{eventId:-}]`).
- **Idempotencia (at-least-once).** Un rebalanceo o un reintento puede re-entregar un mensaje:
  ms-areas guarda cada `eventId` en `evento_procesado` **en la misma transacción** que la
  estadística (resultado `DUPLICADO`); ms-reportes no audita dos veces el mismo `eventId`
  (`existsByEventId`); ms-metricas descarta repetidos con un caché LRU acotado
  ([`CacheIdempotencia`](ms-metricas/src/main/java/com/areasverdes/metricas/service/CacheIdempotencia.java)).
- **Eventos del simulador.** Comparten tópicos con los reales, así que los consumidores de negocio
  los ignoran por `origen = "simulador"` y confirman el offset sin DLT: ms-areas devuelve
  `IGNORADO_SIMULADOR` antes de tocar la BD (`EstadisticaAreaService.esDelSimulador`) y ms-reportes
  no los audita (`MantenimientoKafkaEvent.esSimulado`). Solo ms-metricas los cuenta (para eso existen).
- **Área inexistente** en ms-areas: se confirma sin estadística ni fila de idempotencia
  (`AREA_INEXISTENTE`); reintentar no lo arreglaría y no es un mensaje corrupto.

### ms-metricas: métricas en tiempo real

`ms-metricas` (puerto **8084**, paquete `com.areasverdes.metricas`) no tiene base de datos: agrega en
memoria los eventos del grupo `metricas-tiempo-real` ([`MetricasService`](ms-metricas/src/main/java/com/areasverdes/metricas/service/MetricasService.java))
y su estado durable es el tópico compactado.

**Métricas calculadas** (`MetricasGlobalesResponse`): total de eventos procesados y duplicados
descartados, **eventos por minuto** (ventana deslizante de 60 s,
[`VentanaDeslizante`](ms-metricas/src/main/java/com/areasverdes/metricas/service/VentanaDeslizante.java)),
eventos por tipo, reportes totales / por estado / por categoría / por área, mantenimientos
programados, en curso y completados, **tiempo promedio de resolución** (de `REPORTE_CREADO` a
`RESUELTO`), mensajes DLT de este grupo y por grupo de origen, últimos mensajes DLT, último evento y
el detalle por área (`MetricasAreaSnapshot`).

| Método | Ruta | Éxito | Qué hace |
|---|---|---|---|
| GET | `/api/metricas` | 200 | Métricas globales de esta instancia + vista global por área |
| GET | `/api/metricas/areas` | 200 | Métricas por área (`MetricasAreaResponse`) |
| GET | `/api/metricas/stream` | 200 `text/event-stream` | SSE: evento `metricas` cada 1 s y apenas cambian (ventanas de 250 ms), [`MetricasStreamService`](ms-metricas/src/main/java/com/areasverdes/metricas/service/MetricasStreamService.java) |
| GET | `/api/metricas/simulador` | 200 | Estado: `activo`, `eventosEnviados`, `erroresDeEnvio`, `finalizaEn`, ... |
| POST | `/api/metricas/simulador/iniciar?eventosPorSegundo=10&duracionSegundos=60` | **202** | Inicia el simulador (máx. 500 ev/s y 3600 s; 400 fuera de rango, 409 si ya corre) |
| POST | `/api/metricas/simulador/detener` | 200 | Lo detiene |
| POST | `/api/metricas/simulador/invalido?tipo=json\|validacion` | **202** | Publica un mensaje fuera de contrato (bytes no JSON, o JSON sin campos obligatorios) para demostrar el DLT |

Todos `@PreAuthorize("hasAuthority('ROLE_Admin')")` (401 / 403); con `KAFKA_HABILITADO=false` el
simulador responde 503. **El SSE también exige JWT**: `EventSource` no permite headers y el token en
la URL quedaría en logs, así que el frontend lo lee con `HttpClient` en modo streaming + `Authorization`
([`metricas.service.ts`](frontend/src/app/core/services/metricas.service.ts),
[`sse-parser.ts`](frontend/src/app/core/services/sse-parser.ts)) y se reconecta solo si el stream se corta
(timeout del `SseEmitter`, reinicio o error de red).

**Simulador** ([`GeneradorEventosSimulados`](ms-metricas/src/main/java/com/areasverdes/metricas/simulador/GeneradorEventosSimulados.java)):
genera eventos **válidos** que recorren el ciclo completo de un reporte (creado → en revisión →
mantenimiento programado → en mantenimiento → iniciado → completado → resuelto) sobre las áreas 9001 a
9005, con varios casos abiertos a la vez. Sirve para ver flujo continuo, consumer lag y rebalanceo.

**Propiedad de particiones y snapshots compactados.** Al arrancar, `TablaSnapshotsMetricas` lee el
tópico compactado completo **antes** de que arranquen los listeners de eventos
(`app.kafka.snapshot.espera-carga-inicial-ms: 15000`), así un reinicio no publica métricas truncadas.
Con varias instancias, los reportes y los mantenimientos de un área pueden quedar en instancias
distintas: cada una publica solo la **parte** de la que es dueña y completa la otra con el último
snapshot del tópico, para que el valor compactado no alterne entre versiones parciales. Los contadores
globales (eventos procesados, por minuto) son **de esa instancia**; la lista por área es global.

**Panel del frontend:** `/admin/metricas` ([`metricas-tiempo-real.component.ts`](frontend/src/app/features/admin/metricas-tiempo-real/metricas-tiempo-real.component.ts)):
eventos por minuto, reportes por estado y por categoría, simulador (iniciar / detener / mensaje
inválido), últimos mensajes en DLT y tabla por área verde.

### ms-kafka-admin: microservicio administrador de Kafka

`ms-kafka-admin` (puerto **8085**, paquete `com.areasverdes.kafkaadmin`) administra el clúster por REST
con el `AdminClient` de Kafka ([`KafkaAdminService`](ms-kafka-admin/src/main/java/com/areasverdes/kafkaadmin/service/KafkaAdminService.java)).
No tiene base de datos ni declara tópicos propios (`spring.kafka.admin.auto-create: false`). Los
controllers no importan clases de Kafka (lo verifica `ControllersSinDependenciaDeKafkaTest`).

Todos con `@PreAuthorize("hasAuthority('ROLE_Admin')")`: **401** sin token, **403** con rol Ciudadano.
Broker caído o timeout del `AdminClient` (`kafka-admin.request-timeout-ms: 5000`,
`api-timeout-ms: 10000`) → **503**. Cuerpo de error `{ timestamp, status, error, message }`.

| Método | Ruta | Éxito | Errores | Qué hace |
|---|---|---|---|---|
| GET | `/api/kafka/cluster` | 200 | 503 | Id del clúster, controller y brokers |
| GET | `/api/kafka/topics?incluirInternos=false` | 200 | 503 | Tópicos con particiones, RF y si son `protegido` |
| GET | `/api/kafka/topics/plataforma/verificacion` | 200 | 503 | Compara los 5 tópicos del contrato con `kafka-admin.plataforma` → `{ cumple, topicos[{ nombre, existe, cumple, diferencias }] }` |
| GET | `/api/kafka/topics/{nombre}` | 200 | 400, 404 | Detalle: por partición líder, réplicas, **ISR**, offsets y mensajes; configs |
| POST | `/api/kafka/topics` | **201** + `Location` | 400, 409 | Crea un tópico. Body: `nombre`, `particiones`, `factorReplicacion` (≤ brokers), `configs` opcionales (whitelist) |
| PATCH | `/api/kafka/topics/{nombre}/configs` | 200 | 400, 404, 409 | `{"retention.ms":"86400000","segment.ms":null}`: fija o restablece (null) configs |
| POST | `/api/kafka/topics/{nombre}/particiones` | 200 | 400, 404, 409 | Amplía al `total` indicado (solo crecer); amplía también su `.DLT` hermana |
| DELETE | `/api/kafka/topics/{nombre}` | **204** | 404, 409 | Elimina un tópico no protegido |
| GET | `/api/kafka/consumer-groups` | 200 | 503 | Grupos con estado, miembros y `lagTotal` |
| GET | `/api/kafka/consumer-groups/{groupId}` | 200 | 400, 404 | Miembros y asignaciones, estrategia, offsets por partición y **lag** |
| POST | `/api/kafka/consumer-groups/{groupId}/reset-offsets` | 200 | 400, 404, 409 | Body: `topico`, `estrategia` (`EARLIEST` \| `LATEST` \| `OFFSET` \| `TIMESTAMP`), `valor`, `crearSiNoExiste` |
| DELETE | `/api/kafka/consumer-groups/{groupId}` | **204** | 404, 409 | Elimina un grupo vacío |

**Protecciones del contrato** (`kafka-admin.protegidos` en [`application.yml`](ms-kafka-admin/src/main/resources/application.yml)
= los 5 tópicos de la plataforma; los internos con prefijo `__` siempre): no se pueden **eliminar**
(409) ni **ampliar sus particiones** (409: la key fija el orden por área y el DLT debe conservar las
mismas particiones), ni cambiar su `cleanup.policy` o bajar su `min.insync.replicas` de 2 (409). Sí se
pueden ajustar configs no destructivas como `retention.ms` o `segment.ms`. Además: solo se aceptan
las claves de la whitelist de [`ReglasConfigTopico`](ms-kafka-admin/src/main/java/com/areasverdes/kafkaadmin/service/ReglasConfigTopico.java)
(400 con cualquier otra), nombres con patrón `^(?!\.{1,2}$)[A-Za-z0-9._-]{1,249}$`,
`min.insync.replicas` ≤ RF, reset y borrado de grupos **solo con el grupo vacío** (409 si tiene
miembros activos: hay que detener el microservicio), y un `groupId` desconocido da 404 salvo
`crearSiNoExiste: true` (evita grupos fantasma por un typo). Cada escritura queda en el log con el
prefijo `[KAFKA-ADMIN]` y el usuario del JWT.

**Verificación de plataforma.** `GET /api/kafka/topics/plataforma/verificacion` revisa existencia,
particiones, RF y cada config del contrato y responde `cumple: true` solo si los 5 tópicos coinciden;
si no, lista las diferencias (`propiedad`, `esperado`, `actual`).

**Panel del frontend:** `/admin/kafka` ([`kafka-panel.component.ts`](frontend/src/app/features/admin/kafka-panel/kafka-panel.component.ts),
[`kafka-admin.service.ts`](frontend/src/app/core/services/kafka-admin.service.ts)): clúster,
verificación del contrato, tópicos (crear, editar configs, ampliar, eliminar) y consumer groups
(detalle con lag, reset de offsets).

### Scripts replicables (`scripts/kafka/`)

Montados en los brokers como `/scripts` (solo lectura). Comparten [`_comun.sh`](scripts/kafka/_comun.sh)
(`BOOTSTRAP`, `KAFKA_BIN`, `KAFKA_SUFIJO` sobreescribibles para usarlos desde el host).

| Script | Uso |
|---|---|
| [`crear-topicos.sh`](scripts/kafka/crear-topicos.sh) | Crea los 5 tópicos (idempotente), re-aplica sus configs y detecta deriva de particiones/RF (exit 2 con `ESTRICTO=1`). Variables `REPLICAS`, `MIN_ISR`, `BOOTSTRAP`. `docker exec areasverdes-kafka-1 bash /scripts/crear-topicos.sh` |
| [`describir.sh`](scripts/kafka/describir.sh) | Tópicos `areasverdes.*` (líder, réplicas, ISR), configs, particiones sub-replicadas, grupos, **lag por partición** y miembros. `docker exec areasverdes-kafka-1 bash /scripts/describir.sh [topico]` |
| [`cambiar-config.sh`](scripts/kafka/cambiar-config.sh) | `kafka-configs --alter` mostrando antes y después. `docker exec areasverdes-kafka-1 bash /scripts/cambiar-config.sh areasverdes.reportes.eventos retention.ms=259200000` |
| [`reset-offsets.sh`](scripts/kafka/reset-offsets.sh) | Reposiciona un grupo (`earliest`, `latest`, `offset N`); **dry-run** por defecto, `--execute` para aplicar; el grupo debe estar inactivo. `docker exec areasverdes-kafka-1 bash /scripts/reset-offsets.sh metricas-tiempo-real areasverdes.reportes.eventos earliest` |

### Monitoreo: consumer lag

```
lag(partición) = LogEndOffset − CurrentOffset        lagTotal(grupo) = Σ lag de sus particiones
```

`LogEndOffset` es el offset del próximo registro a escribir y `CurrentOffset` el último offset
confirmado por el grupo (`OffsetParticionResponse`: `logEndOffset`, `offsetComprometido`, `lag`). Un
lag que crece sostenidamente indica que el grupo no da abasto (más instancias, hasta el número de
particiones) o está detenido; un lag que sube con una ráfaga y vuelve a 0 es normal.

Dónde verlo:

- **ms-kafka-admin:** `GET /api/kafka/consumer-groups` (`lagTotal` de cada grupo) y
  `GET /api/kafka/consumer-groups/{groupId}` (lag por partición); en el panel `/admin/kafka`.
- **Kafka UI:** <http://localhost:8090> → *Consumers* (lag por grupo y partición) y *Topics →
  Partitions* (ISR, offsets).
- **`describir.sh`:** sección `LAG POR GRUPO` (`CURRENT-OFFSET`, `LOG-END-OFFSET`, `LAG`).

Otros indicadores: particiones sub-replicadas (`describir.sh` o `kafka-topics --describe
--under-replicated-partitions`), `erroresDeEnvio` del simulador, el contador
`areasverdes.kafka.publicacion` de ms-reportes, la tabla `kafka_outbox_evento` de ms-areas (pendientes
y `intentos`) y los mensajes DLT del panel de métricas.

### Guion de demo

Con RabbitMQ, Kafka (`kafka-init` en `Exited (0)`), los cinco microservicios y el frontend levantados.
`$TOKEN` es un access token con rol **Admin** (el de los otros servicios).

```bash
M=http://localhost:8084/api/metricas
KA=http://localhost:8085/api/kafka
H="Authorization: Bearer $TOKEN"
```

1. **Plataforma sana y contrato.**
   ```bash
   curl -s $KA/cluster -H "$H"                              # 3 brokers
   curl -s $KA/topics/plataforma/verificacion -H "$H"       # "cumple": true
   curl -s $KA/consumer-groups -H "$H"                      # 6 grupos STABLE
   ```
2. **Flujo continuo con el simulador.** Abrí `/admin/metricas` y luego:
   ```bash
   curl -s -X POST "$M/simulador/iniciar?eventosPorSegundo=50&duracionSegundos=120" -H "$H"   # 202
   curl -s $M/simulador -H "$H"                              # eventosEnviados crece, erroresDeEnvio 0
   ```
   El panel se actualiza cada segundo por SSE (eventos por minuto, reportes por estado/categoría).
3. **Key → misma partición.** Primero detené el simulador (si no, el consumidor de abajo no
   termina: `--timeout-ms` solo corre cuando dejan de llegar mensajes):
   ```bash
   curl -s -X POST $M/simulador/detener -H "$H"
   ```
   Creá dos reportes del área 2 desde la app (o con
   `curl -X POST http://localhost:8081/api/reportes -H "$H" -H 'Content-Type: application/json' -d '{"areaVerdeId":2,"descripcion":"Rama caída","categoria":"PODA"}'`)
   y leé el tópico mostrando partición y offset:
   ```bash
   docker exec areasverdes-kafka-1 kafka-console-consumer --bootstrap-server kafka-1:29092 \
     --topic areasverdes.reportes.eventos --from-beginning --timeout-ms 10000 \
     --property print.key=true --property print.partition=true --property print.offset=true \
     | grep -v '"origen":"simulador"'
   ```
   Todas las líneas con key `2` muestran la **misma partición**, con offsets crecientes.
4. **Escalar ms-metricas a 2 instancias y rebalanceo.** En otra terminal:
   ```bash
   cd ms-metricas && SERVER_PORT=8094 mvn spring-boot:run    # mismas variables AZURE_* que la 8084
   curl -s $KA/consumer-groups/metricas-tiempo-real -H "$H"   # 12 miembros, particiones repartidas
   ```
   Con el simulador corriendo, `GET http://localhost:8084/api/metricas` y
   `GET http://localhost:8094/api/metricas` muestran `totalEventosProcesados` creciendo en **ambas**
   (cada una con sus particiones). Al detener la 8094, el `CooperativeStickyAssignor` devuelve sus
   particiones a la 8084 sin frenar las que ya tenía.
5. **Caída de un broker.** Con el simulador corriendo:
   ```bash
   docker stop areasverdes-kafka-2
   docker exec areasverdes-kafka-1 bash /scripts/describir.sh areasverdes.reportes.eventos   # líderes en 1 y 3, Isr: 1,3
   curl -s $M/simulador -H "$H"                              # erroresDeEnvio sigue en 0 (2 réplicas in-sync ≥ min.insync.replicas)
   docker start areasverdes-kafka-2
   docker exec areasverdes-kafka-1 kafka-topics --bootstrap-server kafka-1:29092 --describe --under-replicated-partitions   # vacío al reintegrarse
   ```
6. **Consumer lag.** Subí la carga (`eventosPorSegundo=200`) y consultá
   `curl -s $KA/consumer-groups/areas-reportes-sync -H "$H"`: `lagTotal` sube durante la ráfaga y
   vuelve a 0 al terminar. También en Kafka UI → *Consumers*.
7. **Mensaje inválido → DLT.**
   ```bash
   curl -s -X POST "$M/simulador/invalido?tipo=json" -H "$H"         # bytes que no son JSON
   curl -s -X POST "$M/simulador/invalido?tipo=validacion" -H "$H"   # JSON sin campos obligatorios
   ```
   Terminan en `areasverdes.reportes.eventos.DLT` sin reintentos: el panel lo muestra en *Últimos
   mensajes en DLT* (una copia por grupo que lo rechazó) y los logs de ms-areas (`[KAFKA DLT]`) y
   ms-metricas (`[KAFKA-DLT]`) registran la causa.
8. **Cambiar la retención vía ms-kafka-admin.**
   ```bash
   curl -s -X PATCH $KA/topics/areasverdes.reportes.eventos/configs -H "$H" \
     -H 'Content-Type: application/json' -d '{"retention.ms":"259200000"}'          # 200, 3 días
   curl -s -X PATCH $KA/topics/areasverdes.reportes.eventos/configs -H "$H" \
     -H 'Content-Type: application/json' -d '{"cleanup.policy":"compact"}'          # 409 protegido
   curl -s -o /dev/null -w '%{http_code}\n' -X DELETE $KA/topics/areasverdes.reportes.eventos -H "$H"   # 409
   ```
9. **Verificación del contrato.** `GET $KA/topics/plataforma/verificacion` muestra ahora la
   diferencia en `retention.ms` (`cumple: false`); se restablece con
   `-d '{"retention.ms":"604800000"}'` (o re-ejecutando `crear-topicos.sh`) y vuelve a `cumple: true`.

### Evidencia de prueba local

Resultados obtenidos el **2026-11-07** contra el clúster de [`docker-compose-kafka.yml`](docker-compose-kafka.yml)
(3 brokers) con los cinco microservicios corriendo en el host. Las pruebas por API usaron tokens
firmados por un emisor OIDC local de prueba (mismo formato de claims que Entra); la última fila
repite el recorrido desde el frontend con el **login real de Microsoft Entra External ID**:

| Prueba | Resultado |
|---|---|
| Arranque de la plataforma | `kafka-init` terminó con **exit 0**; los **5 tópicos** con **RF 3** e **ISR completo** (3 réplicas in-sync en cada partición) |
| Consumer groups | Los **6 grupos** (`areas-reportes-sync`, `areas-dlt`, `reportes-auditoria`, `reportes-dlt`, `metricas-tiempo-real`, `metricas-dlt`) en estado **STABLE** |
| Seguridad de ms-kafka-admin | **401** sin token, **403** con rol Ciudadano, **200** con rol Admin |
| Verificación del contrato | `GET /api/kafka/topics/plataforma/verificacion` → **`cumple = true`** |
| Flujo de negocio | 2 reportes (PODA y BASURA) en el área 2 → mantenimiento programado → `EN_CURSO` → `COMPLETADO` produjo **9 eventos**: `REPORTE_CREADO` ×2, `REPORTE_ESTADO_CAMBIADO` ×4, `MANTENIMIENTO_*` ×3 |
| Coexistencia con RabbitMQ | Los reportes quedaron **`RESUELTO` vía RabbitMQ** (comando de mantenimiento completado); Kafka no intervino en ese cambio |
| Auditoría (ms-reportes) | `GET /api/reportes/auditoria-mantenimientos` con **3 filas** (programado, iniciado, completado) |
| Estadística (ms-areas) | Área 2: **`reportesRecibidosTotal = 2`**, **`reportesResueltosTotal = 2`** |
| Métricas (ms-metricas) | Tiempo promedio de resolución **~12 s** |
| Orden por key | Todos los eventos del área 2 en la **partición 2** de `areasverdes.reportes.eventos`, offsets **0..5** |
| DLT | JSON mal formado y evento inválido terminaron en **`areasverdes.reportes.eventos.DLT`**, registrados por `areas-reportes-sync` y `metricas-tiempo-real` (una copia por grupo) |
| Caída de broker | Simulador a **200 ev/s × 25 s = 5000 eventos** con **0 errores de envío** mientras se detenía `areasverdes-kafka-2`: líderes reasignados, ISR **1,3**; al volver, **0 particiones sub-replicadas** |
| Consumer lag | El lag de `areas-reportes-sync` llegó a **154** durante la ráfaga y bajó a **0** |
| Escalado | Con 2 instancias de ms-metricas (8084 y 8094) el grupo `metricas-tiempo-real` tuvo **12 miembros** y **ambas procesaron** eventos (**5786 / 223** en una segunda corrida: el reparto depende de qué particiones reciben los casos del simulador) |
| Integración con Azure (Entra External ID) | Microservicios con `AZURE_ISSUER_URI` del tenant CIAM y `AZURE_API_CLIENT_ID` de `areas-verdes-api`; login real en el frontend con una cuenta **Admin**. Con el access token de MSAL: panel **Kafka** (clúster, verificación del contrato, tópicos y consumer groups) → **200** en ms-kafka-admin; panel **Métricas en vivo** con el stream SSE `GET /api/metricas/stream` → **200** autenticado por `Authorization: Bearer` (sin token en la URL); simulador iniciado desde la UI → **202** y métricas actualizándose en vivo; mensaje inválido desde la UI → visible en el DLT. Sin respuestas 401/403 en los logs |

### Nota para la presentación: rúbrica EP5

Mapeo de cada indicador de la EP5 (nombres resumidos) a los archivos donde se demuestra:

| # | Indicador | Archivos / evidencia |
|---|---|---|
| 1 | Justificación de Kafka frente a RabbitMQ y arquitectura combinada | [Por qué Kafka además de RabbitMQ](#por-qué-kafka-además-de-rabbitmq) (tabla + diagrama), comentarios de [`docker-compose-kafka.yml`](docker-compose-kafka.yml) y de cada `KafkaConfig` |
| 2 | Infraestructura del clúster (multi-broker, replicación, tolerancia a fallos) | [`docker-compose-kafka.yml`](docker-compose-kafka.yml), [`crear-topicos.sh`](scripts/kafka/crear-topicos.sh), demo paso 5 |
| 3 | Diseño de tópicos, particiones, retención y key | [`crear-topicos.sh`](scripts/kafka/crear-topicos.sh), [`KafkaTopics` (ms-areas)](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/KafkaTopics.java), `topicosAreasVerdes` en [`KafkaConfig` (ms-areas)](ms-areas/src/main/java/com/areasverdes/areas/config/KafkaConfig.java), `kafka-admin.plataforma` en [`application.yml`](ms-kafka-admin/src/main/resources/application.yml) |
| 4 | Productores confiables y contrato de eventos | [`ReporteKafkaProducer`](ms-reportes/src/main/java/com/areasverdes/reportes/messaging/kafka/ReporteKafkaProducer.java), [`ReporteKafkaEventRelay`](ms-reportes/src/main/java/com/areasverdes/reportes/messaging/kafka/ReporteKafkaEventRelay.java), [`MantenimientoKafkaProducer`](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/MantenimientoKafkaProducer.java), [`KafkaOutboxRelay`](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/KafkaOutboxRelay.java), `spring.kafka.producer` de cada `application.yml` |
| 5 | Consumidores y consumer groups (paralelismo, rebalanceo) | [`ReporteKafkaListener`](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/ReporteKafkaListener.java), [`MantenimientoKafkaListener`](ms-reportes/src/main/java/com/areasverdes/reportes/messaging/kafka/MantenimientoKafkaListener.java), [`ReporteEventosListener`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/ReporteEventosListener.java), [`AsignacionParticiones`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/AsignacionParticiones.java), demo paso 4 |
| 6 | Manejo de errores, reintentos y DLT | `kafkaErrorHandler` en [ms-areas](ms-areas/src/main/java/com/areasverdes/areas/config/KafkaConfig.java), [ms-reportes](ms-reportes/src/main/java/com/areasverdes/reportes/config/KafkaConfig.java) y [ms-metricas](ms-metricas/src/main/java/com/areasverdes/metricas/config/KafkaConfig.java); [`ReporteDltListener`](ms-areas/src/main/java/com/areasverdes/areas/messaging/kafka/ReporteDltListener.java), [`MantenimientoDltListener`](ms-reportes/src/main/java/com/areasverdes/reportes/messaging/kafka/MantenimientoDltListener.java), [`DltListener`](ms-metricas/src/main/java/com/areasverdes/metricas/messaging/kafka/DltListener.java); demo paso 7 |
| 7 | Microservicio administrador de Kafka | [`KafkaAdminService`](ms-kafka-admin/src/main/java/com/areasverdes/kafkaadmin/service/KafkaAdminService.java), [`TopicAdminController`](ms-kafka-admin/src/main/java/com/areasverdes/kafkaadmin/controller/TopicAdminController.java), [`ConsumerGroupAdminController`](ms-kafka-admin/src/main/java/com/areasverdes/kafkaadmin/controller/ConsumerGroupAdminController.java), [`ReglasConfigTopico`](ms-kafka-admin/src/main/java/com/areasverdes/kafkaadmin/service/ReglasConfigTopico.java), `KafkaAdminSecurityTest`; demo pasos 8 y 9 |
| 8 | Monitoreo (consumer lag, ISR) y retención | [`describir.sh`](scripts/kafka/describir.sh), [`OffsetParticionResponse`](ms-kafka-admin/src/main/java/com/areasverdes/kafkaadmin/dto/OffsetParticionResponse.java), Kafka UI (8090), [`cambiar-config.sh`](scripts/kafka/cambiar-config.sh); demo pasos 6 y 8 |
| 9 | Procesamiento en tiempo real e integración con el frontend | [`MetricasService`](ms-metricas/src/main/java/com/areasverdes/metricas/service/MetricasService.java), [`MetricasStreamService`](ms-metricas/src/main/java/com/areasverdes/metricas/service/MetricasStreamService.java), [`SimuladorEventosService`](ms-metricas/src/main/java/com/areasverdes/metricas/simulador/SimuladorEventosService.java), [`metricas-tiempo-real.component.ts`](frontend/src/app/features/admin/metricas-tiempo-real/metricas-tiempo-real.component.ts), [`kafka-panel.component.ts`](frontend/src/app/features/admin/kafka-panel/kafka-panel.component.ts); demo pasos 2 y 3 |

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
cd ms-reportes && mvn test   # JUnit: 401/403/200 + reportes + consumidores (ACK manual) + DLQ por cola + monitor + Pub/Sub + cliente RPC + outbox
cd ms-areas    && mvn test   # JUnit: mantenimientos + outbox/relay/confirms + suscriptor Pub/Sub (ACK manual) + servidor RPC
cd ms-metricas    && mvn test   # JUnit: seguridad, contrato de eventos, métricas, simulador, Kafka embebido
cd ms-kafka-admin && mvn test   # JUnit: seguridad, API (400/404/409/503), reglas de configs, contrato de plataforma
cd frontend    && npm test   # Karma/Jasmine
```

Los tests de Kafka de ms-areas, ms-reportes, ms-metricas y ms-kafka-admin usan el broker embebido de
`spring-kafka-test` (RF 1); no necesitan el clúster de Docker.
