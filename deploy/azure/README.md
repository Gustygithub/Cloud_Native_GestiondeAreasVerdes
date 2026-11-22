# Despliegue en Azure (VM con Docker + PostgreSQL Flexible)

Este despliegue publica todo Áreas Verdes bajo **un solo dominio HTTPS**:

```
https://<etiqueta>.<región>.cloudapp.azure.com
```

Una VM Linux corre todo con Docker: Kafka, RabbitMQ, los 5 microservicios, Kafka UI y
**Caddy**. Caddy sirve el frontend y hace de reverse proxy hacia cada microservicio. La
base de datos es un **Azure Database for PostgreSQL Flexible Server** con dos bases,
`areas_db` y `reportes_db`.

| Archivo | Para qué sirve |
|---|---|
| `desplegar.sh` | Crea o reutiliza los recursos, compila, copia a la VM, ejecuta `docker compose up` y verifica el resultado. Es idempotente. |
| `apagar.sh` | Desasigna la VM y detiene PostgreSQL (`--encender` las vuelve a encender, `--estado` muestra el estado). |
| `destruir.sh` | Borra el grupo de recursos completo. Pide confirmación explícita. |
| `cloud-init.yml` | Primer arranque de la VM: instala Docker Engine y el plugin compose, rsync, rotación de logs y swap. |
| `.env` | **Lo genera `desplegar.sh`.** Contiene secretos y no se versiona. |

En `deploy/azure/` también están `docker-compose.yml`, `Caddyfile`, `Dockerfile.servicio`
(la imagen común de los 5 microservicios), `rabbitmq/aplicar-politicas.sh` y
`.env.ejemplo`. `desplegar.sh` los copia a la VM tal como están.

## Arquitectura

```mermaid
flowchart LR
  U[Navegador] -- HTTPS 443 --> C
  subgraph VM["VM Ubuntu · Standard_B4ms · Docker"]
    C["Caddy<br/>Let's Encrypt"]
    F[/"frontend<br/>dist/frontend/browser"/]
    C -- "/" (fallback de SPA) --> F
    C -- "/svc/reportes/*" --> R[ms-reportes :8081]
    C -- "/svc/areas/*" --> A[ms-areas :8082]
    C -- "/svc/rabbit-admin/*" --> RA[ms-rabbit-admin :8083]
    C -- "/svc/metricas/* (SSE sin buffer)" --> M[ms-metricas :8084]
    C -- "/svc/kafka-admin/*" --> KA[ms-kafka-admin :8085]
    R & A & RA --> MQ[(RabbitMQ)]
    R & A & M & KA --> K[("Kafka ×3<br/>+ ZooKeeper<br/>+ kafka-init")]
    UI[Kafka UI] --> K
  end
  R -- "JDBC sslmode=require" --> PG[("PostgreSQL Flexible 16<br/>B1ms · areas_db / reportes_db")]
  A -- "JDBC sslmode=require" --> PG
  U -. "login PKCE" .-> E["Entra External ID<br/>ciamlogin.com"]
  Dev[Quien despliega] -. "SSH 22 (solo su IP) · túnel a Kafka UI" .-> VM
```

- **Mismo origen.** El frontend y las APIs comparten dominio, así que no hay CORS entre
  dominios. `CORS_ALLOWED_ORIGINS` igual se fija en `https://<dominio>`.
- **Ruteo por prefijo con strip** (`handle_path`). Algunas rutas se repiten entre
  servicios, por ejemplo `/api/admin/outbox` existe en ms-areas y en ms-reportes. Por eso
  cada servicio tiene su prefijo: `/svc/areas/api/admin/outbox` llega a ms-areas como
  `/api/admin/outbox`.
- **Puertos.** Los microservicios, RabbitMQ y Kafka **no publican puertos** a Internet. El
  NSG solo deja entrar el 22, y solo desde la IP pública de quien ejecuta
  `desplegar.sh`; el 80 (redirección y desafío ACME) y el 443.
- **Kafka UI** (solo lectura) no publica puertos. Se usa en `https://<dominio>/kafka-ui/`
  detrás de Caddy con basic auth (`KAFKA_UI_USER` y `KAFKA_UI_PASSWORD_HASH`), o con un
  túnel SSH a `127.0.0.1:8090` de la VM.
- **PostgreSQL** tiene acceso público, pero el firewall solo admite la IP de la VM.
  `PG_PERMITIR_IP_LOCAL=1` agrega también la IP de quien despliega.

## Costos aproximados

Son precios de pago por uso en USD, aproximados (región `eastus2`; `brazilsouth` es entre
30 % y 50 % más cara). Conviene verificarlos en la
[calculadora de precios](https://azure.microsoft.com/pricing/calculator/).

| Recurso | Encendido | Apagado (`apagar.sh`) |
|---|---|---|
| VM Standard_B4ms (4 vCPU, 16 GB) | ~0,17 USD/h (~120 USD/mes 24×7) | 0 (desasignada) |
| Disco SO StandardSSD 64 GB | ~5 USD/mes | ~5 USD/mes |
| IP pública Standard (estática) | ~3,6 USD/mes | ~3,6 USD/mes |
| PostgreSQL Flexible B1ms | ~0,018 USD/h (~13 USD/mes) | 0 de cómputo |
| Almacenamiento PostgreSQL 32 GB + backups 7 días | ~4 USD/mes | ~4 USD/mes |

Con todo encendido el costo ronda los **0,20 USD por hora**. Una demo de 4 horas cuesta
alrededor de 1 USD. Si se deja encendido 24×7, se gastan los 100 USD de Azure for Students
en unas 3 semanas. **Hay que apagarlo al terminar** con `./deploy/azure/apagar.sh`.

Si el crédito aprieta, `VM_TAMANO=Standard_B2ms` (8 GB) cuesta la mitad. Con 3 brokers,
ZooKeeper, RabbitMQ y 5 JVM queda justo de memoria: los `mem_limit` de `docker-compose.yml`
suman unos 11 GB, así que habría que bajarlos (y `KAFKA_HEAP_OPTS` / `MS_JAVA_TOOL_OPTIONS`).

## Requisitos

- Azure CLI (`az login` hecho) con una suscripción activa (Azure for Students sirve).
- `ssh`, `curl`, `openssl`, `tar` y, para compilar, Java 17, Maven, Node y npm (los del
  README principal).
- Una clave SSH. Se usa `~/.ssh/id_ed25519` o `~/.ssh/id_rsa`; si no hay ninguna, se genera
  `~/.ssh/id_ed25519_areasverdes`.

## Paso a paso

```bash
az login
./deploy/azure/desplegar.sh
```

El script hace, en orden:

1. Verifica las herramientas, la sesión (`az account show`) y la suscripción. Con
   `SUSCRIPCION=<id o nombre>` elige otra.
2. Registra los providers `Microsoft.Compute`, `Microsoft.Network` y
   `Microsoft.DBforPostgreSQL`.
3. **Elige la región.** Si `UBICACION` viene vacía, prueba en orden
   `brazilsouth eastus2 eastus …` (variable `UBICACIONES_CANDIDATAS`). Se queda con la
   primera que cumple tres condiciones: está permitida por la política de la suscripción,
   ofrece `Standard_B1ms` en `az postgres flexible-server list-skus` y no restringe el
   tamaño de VM. Si el grupo ya existe, usa la región del grupo.
4. **Pide los secretos.** Usa la variable de entorno si existe; si no, el `.env` de un
   despliegue anterior; si no, los pide con `read -s`. Con Enter genera uno aleatorio.
5. **Compila antes de crear recursos**, así un error de build no gasta crédito:
   - Ejecuta `mvn -q -B package -DskipTests` en cada `ms-*`.
   - Ejecuta `ng build --configuration production`. `environment.prod.ts` arma las URLs
     con `window.location.origin` (`/svc/<servicio>/api` y el `redirectUri`), así que el
     mismo build sirve para cualquier dominio. Si el archivo volviera a traer marcadores
     `REEMPLAZAR`, el script se detiene.
6. Crea o reutiliza el grupo `rg-areasverdes` y el NSG (22 desde tu IP, 80 y 443).
7. Crea la VM Ubuntu 24.04 con `cloud-init.yml`, IP estática y etiqueta DNS
   `areasverdes-<sufijo>`. Si la VM está desasignada, la enciende.
8. Crea PostgreSQL Flexible: versión 16, Burstable B1ms, 32 GB, sin alta disponibilidad,
   con la regla de firewall `permitir-vm` y las bases `areas_db` y `reportes_db`. Si está
   detenido, lo enciende.
9. Espera el SSH y `cloud-init status --wait`.
10. Genera `deploy/azure/.env` con permisos 600. Si `.gitignore` no lo cubre, lo agrega a
    `.git/info/exclude`.
11. **Copia por SSH** (un tar comprimido que se sincroniza con `rsync --delete` dentro de
    la VM) solo lo necesario a `/opt/areasverdes`, con la misma estructura del repo:
    `deploy/`, los jars `ms-*/target/*-0.0.1-SNAPSHOT.jar`, `frontend/dist/frontend/browser`,
    `scripts/kafka` y `rabbitmq/`. El repo es privado y la VM no lo clona.
12. Ejecuta `docker compose config -q` y levanta primero solo RabbitMQ
    (`up -d --wait rabbitmq`). Ahí crea o actualiza el usuario propio con
    `rabbitmqctl` (la clave viaja por stdin). Esto importa porque `RABBITMQ_DEFAULT_USER` y
    `RABBITMQ_DEFAULT_PASS` solo actúan con el volumen vacío: si la clave cambió en un
    redespliegue, se aplica antes de que `rabbitmq-init` y los microservicios se autentiquen.
13. Ejecuta `up -d --build --remove-orphans` y reinicia Caddy, para que vuelva a montar el
    Caddyfile y el dist.
14. Espera a que todos los contenedores estén `running` y `healthy`, y a que los one-shot
    `kafka-init` y `rabbitmq-init` terminen con `Exited (0)`. El tope es `ESPERA_MAX_SEG`,
    900 s por defecto.
15. Carga los datos semilla de áreas (ver más abajo).
16. Verifica `https://<dominio>/` y `https://<dominio>/svc/<servicio>/api/health` en los
    5 servicios.
17. Intenta registrar la Redirect URI en Entra (ver más abajo) y muestra la URL y los
    comandos útiles.

### Variables de configuración

| Variable | Default | Uso |
|---|---|---|
| `SUSCRIPCION` | la activa | Id o nombre de la suscripción |
| `RG` | `rg-areasverdes` | Grupo de recursos |
| `UBICACION` | autodetectada | Región (p. ej. `eastus2`) |
| `VM_TAMANO` | `Standard_B4ms` | Tamaño de la VM |
| `VM_IMAGEN` | `Canonical:ubuntu-24_04-lts:server:latest` | Imagen (22.04: `Canonical:0001-com-ubuntu-server-jammy:22_04-lts-gen2:latest`) |
| `DNS_LABEL` | `areasverdes-<sufijo>` | Etiqueta DNS. El sufijo sale de un hash de la suscripción, así que es estable entre ejecuciones |
| `PG_SERVIDOR` | `pg-areasverdes-<sufijo>` | Nombre del servidor PostgreSQL (único global) |
| `PG_ADMIN` | `areasadmin` | Usuario administrador de PostgreSQL (`DB_USER`) |
| `PG_PERMITIR_IP_LOCAL` | `0` | `1` = abre el firewall de PostgreSQL también para tu IP |
| `CADDY_ACME_EMAIL` | vacío | Correo opcional para avisos de Let's Encrypt |
| `SEMBRAR_AREAS` | `1` | Carga `ms-areas/.../data.sql` si `areas_verdes` está vacía |
| `OMITIR_BUILD` | `0` | `1` = reutiliza los jars y el dist ya compilados |
| `COMPOSE_ARCHIVO` | `deploy/azure/docker-compose.yml` | Compose del despliegue (ruta relativa al repo) |
| `MS_JAVA_TOOL_OPTIONS` | `-XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError` | JVM de los microservicios. El porcentaje se calcula sobre el `mem_limit` de cada contenedor (`docker-compose.yml`); el 40% restante queda para metaspace, hilos y buffers de Kafka/RabbitMQ, para que el cgroup no mate el contenedor |
| `TZ_SERVICIOS` | `America/Santiago` | Zona horaria de los microservicios (`TZ`) |
| `RABBITMQ_ASEGURAR_USUARIO` | `1` | `0` = no tocar usuarios de RabbitMQ con `rabbitmqctl` |
| `ACTUALIZAR_REDIRECT_ENTRA` | `1` | `0` = no intentar tocar la App Registration |

### Contenido de `deploy/azure/.env`

Son las mismas variables de [`.env.ejemplo`](.env.ejemplo), que usan `docker-compose.yml` y el
`Caddyfile`. Todos los valores van entre comillas simples, para que compose los tome
literales (el hash bcrypt lleva `$`).

| Variable | Valor |
|---|---|
| `DOMINIO`, `CADDY_ACME_EMAIL` | `<label>.<región>.cloudapp.azure.com` y un correo opcional. El compose deriva de `DOMINIO` el valor `CORS_ALLOWED_ORIGINS=https://<dominio>` |
| `AZURE_ISSUER_URI`, `AZURE_API_CLIENT_ID` | Issuer CIAM del tenant `5e8879be-…` y la audiencia `40ef3baa-…` |
| `DB_HOST`, `DB_PORT`, `DB_USER`, `DB_PASSWORD`, `DB_SSLMODE` | Datos del Flexible Server (`sslmode=require`). El compose fija `APP_PROFILE=prod` |
| `DB_NAME_AREAS`, `DB_NAME_REPORTES` | `areas_db` y `reportes_db`. El compose los mapea a `DB_NAME` de ms-areas y de ms-reportes |
| `RABBITMQ_USER`, `RABBITMQ_PASSWORD` | Usuario propio del broker (no `guest`). El compose arma `RABBITMQ_URL`, `RABBITMQ_DEFAULT_*` y `RABBITMQ_MGMT_*` con ellos |
| `KAFKA_UI_USER`, `KAFKA_UI_PASSWORD_HASH` | Basic auth de `/kafka-ui/` en Caddy. **Solo se guarda el hash bcrypt**, generado con `caddy hash-password` en la VM con la clave por stdin. Si la clave se generó al azar, el script la muestra una única vez al final |
| `MS_JAVA_TOOL_OPTIONS`, `TZ` | Opciones de la JVM y zona horaria de los microservicios |

Los perfiles `prod` de ms-areas y ms-reportes leen exactamente
`DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD` y `DB_SSLMODE`
(`jdbc:postgresql://${DB_HOST}:${DB_PORT:5432}/${DB_NAME}?sslmode=${DB_SSLMODE:require}`).
Las tablas las crea Hibernate (`ddl-auto: update`) en el primer arranque.

### Datos semilla de áreas

`data.sql` solo se ejecuta con H2 (perfil `local`), así que en `prod` las bases arrancan
vacías. Además el archivo no es idempotente: ejecutarlo dos veces duplica las áreas. Con `SEMBRAR_AREAS=1`, que es el default, `desplegar.sh` hace lo siguiente:

1. Espera a que ms-areas cree la tabla `areas_verdes`.
2. **Si la tabla está vacía**, carga el mismo `ms-areas/src/main/resources/data.sql` del
   perfil local: Plaza de Armas, Parque Bicentenario y Jardín Los Aromos. Lo hace en una
   transacción, con un `psql` en contenedor desde la VM.

Esa comprobación previa es lo que lo hace seguro de repetir. No inventa datos nuevos y
nunca toca una tabla con filas. Los reportes y ciudadanos de
ejemplo **no** se cargan. Con `SEMBRAR_AREAS=0`, las áreas se crean desde el **Panel
Admin** del frontend (rol Admin), o con `POST /svc/areas/api/areas-verdes` y un token de
Admin.

## Login con Entra External ID (obligatorio)

MSAL redirige a `https://<dominio>`. Esa URL tiene que estar registrada como **Redirect
URI de plataforma "Single-page application"** en la App Registration
**green-areas-management-frontend** (client ID `6200423c-0411-4fa5-9c11-cdf38959e059`)
del tenant de Entra External ID `5e8879be-9f66-466a-8706-2a4acaa1d3b4`:

> Entra admin center → cambiar al tenant externo → App registrations →
> green-areas-management-frontend → Authentication → Single-page application → Add URI →
> `https://<dominio>` → Save.

`desplegar.sh` intenta agregarla por su cuenta (`az ad app show` y un PATCH a Microsoft
Graph). Eso solo funciona si la sesión de `az` está en ese tenant y tiene permisos sobre la
App Registration, por ejemplo con `az login --tenant 5e8879be-… --allow-no-subscriptions`.
Si no puede, no falla: muestra el recordatorio. Sin esta URI, el login falla con
`AADSTS50011`.

## Verificación

```bash
D=<dominio>   # lo imprime desplegar.sh
curl -I https://$D/                                  # 200, certificado válido
curl -s https://$D/svc/areas/api/health              # 200 sin token
curl -s -o /dev/null -w '%{http_code}\n' https://$D/svc/reportes/api/reportes   # 401 sin token
curl -s -o /dev/null -w '%{http_code}\n' https://$D/svc/kafka-admin/api/kafka/topics  # 401 sin token
```

Dentro de la VM:

```bash
ssh -i ~/.ssh/id_ed25519 -o UserKnownHostsFile=~/.ssh/known_hosts_areasverdes azureuser@$D
cd /opt/areasverdes
DC="docker compose -p areasverdes -f deploy/azure/docker-compose.yml --env-file deploy/azure/.env"
$DC ps -a                         # todo running/healthy; kafka-init "Exited (0)"
$DC logs -f --tail=200 ms-areas   # logs de un servicio
$DC exec kafka-1 bash /scripts/describir.sh   # tópicos, particiones, ISR
```

En el navegador:

1. Abrir `https://<dominio>` e iniciar sesión con un usuario del tenant.
2. Comprobar que se listan las áreas.
3. Crear un reporte.
4. En el Panel Admin, revisar el outbox y RabbitMQ.
5. En Métricas, comprobar que el SSE se actualiza en vivo.

**Kafka UI** está en `https://<dominio>/kafka-ui/`: pide el usuario `KAFKA_UI_USER` y su
clave, y es de solo lectura. También se puede abrir con un túnel SSH, sin pasar por
Internet:

```bash
ssh -i ~/.ssh/id_ed25519 -o UserKnownHostsFile=~/.ssh/known_hosts_areasverdes \
    -N -L 8090:127.0.0.1:8090 azureuser@<dominio>
# abrir http://localhost:8090/kafka-ui/
```

La UI de gestión de RabbitMQ se abre igual, con `-L 15672:127.0.0.1:15672`, y entra con
`RABBITMQ_USER` y su clave.

## Apagar, encender y borrar

```bash
./deploy/azure/apagar.sh              # deallocate de la VM + stop de PostgreSQL
./deploy/azure/apagar.sh --estado
./deploy/azure/apagar.sh --encender   # o ./deploy/azure/desplegar.sh (también redespliega)
./deploy/azure/destruir.sh            # borra rg-areasverdes (pide escribir el nombre)
```

- La VM desasignada no cobra cómputo. El disco y la IP estática siguen cobrándose, así que
  el dominio no cambia.
- Azure **reenciende PostgreSQL solo a los 7 días** de detenido. Si el despliegue sigue
  sin usarse, hay que volver a ejecutar `apagar.sh`.
- Al encender, los contenedores arrancan solos (`restart: unless-stopped`).
- `destruir.sh` además borra el `.env` local y `~/.ssh/known_hosts_areasverdes`.

## Problemas frecuentes

| Síntoma | Causa y solución |
|---|---|
| `RequestDisallowedByPolicy` / `LocationIsOfferRestricted` | Azure for Students restringe regiones. Ejecutar con `UBICACION=eastus2` (u otra de la lista de política que muestra el script). Si el grupo quedó creado en la región mala, borrarlo con `destruir.sh` |
| SSH `Connection timed out` | Cambió tu IP pública. Volver a ejecutar `desplegar.sh`, que actualiza la regla `permitir-ssh` |
| Frontend responde `000` o error de TLS los primeros minutos | Caddy todavía está pidiendo el certificado. Revisar `$DC logs caddy`; el 80 y el 443 deben estar abiertos en el NSG |
| `kafka-init` termina con `Exited (2)` | Deriva de particiones o de RF respecto al contrato. Ver la sección Kafka del README principal |
| ms-areas / ms-reportes: `password authentication failed` | La `DB_PASSWORD` no coincide con la del servidor. Corregirla con `az postgres flexible-server update -g rg-areasverdes -n <pg> --admin-password ...` y volver a desplegar |
| ms-areas / ms-reportes: `Connection refused` o timeout a PostgreSQL | El servidor está detenido, o cambió la IP de la VM. `desplegar.sh` vuelve a aplicar la regla `permitir-vm` |
| `AADSTS50011` en el login | Falta la Redirect URI SPA `https://<dominio>` (ver arriba) |

## Despliegue realizado (18-11-2026)

Recursos creados en la suscripción **Azure for Students** (directorio Duoc UC), región **brazilsouth**:

| Recurso | Nombre | Detalle |
|---|---|---|
| Grupo de recursos | `rg-areasverdes` | Contiene todo el proyecto |
| Máquina virtual (IaaS) | `vm-areasverdes` | Standard_B4ms (4 vCPU / 16 GB), Ubuntu 22.04, Docker 29 |
| IP pública + DNS | `areasverdes-cv.brazilsouth.cloudapp.azure.com` | NSG: solo 22 (llave SSH), 80 y 443 |
| PostgreSQL Flexible (PaaS) | `pg-areasverdes-cv` | v16, Burstable B1ms, SSL obligatorio; bases `areas_db` y `reportes_db` |
| Firewall de PostgreSQL | `permitir-vm` | Solo la IP pública de la VM |

La identidad (Entra External ID) vive en otro directorio (Organización Contoso); el backend valida
los tokens contra su issuer. Los secretos (clave de PostgreSQL, RabbitMQ y Kafka UI) se generaron o
guardaron **dentro de la VM** (`/opt/areasverdes/*`, permisos 600) y el `.env` real nunca se versiona.

Verificación: los 5 microservicios responden `UP` en `https://<DOMINIO>/svc/<servicio>/api/health`,
el frontend responde 200, la API sin token responde 401 y el certificado lo emite Let's Encrypt.
