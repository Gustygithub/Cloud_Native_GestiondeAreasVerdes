#!/usr/bin/env bash
# =============================================================================
# Despliegue de Áreas Verdes en Azure (una VM con Docker + PostgreSQL Flexible).
#
#   VM Ubuntu (Docker) ── Caddy (HTTPS) ── frontend + /svc/<servicio>/* ── 5 microservicios
#                     └── Kafka (3 brokers + ZooKeeper + kafka-init) + RabbitMQ + Kafka UI
#   Azure Database for PostgreSQL Flexible Server: areas_db y reportes_db
#
# Idempotente: se puede volver a ejecutar para redesplegar (recompila, copia y hace
# `docker compose up -d --build`); los recursos que ya existen se reutilizan, y si la VM
# o PostgreSQL están apagados (apagar.sh) se encienden.
#
# Uso:
#   ./deploy/azure/desplegar.sh
#   SUSCRIPCION=<id|nombre> UBICACION=eastus2 VM_TAMANO=Standard_B4ms ./deploy/azure/desplegar.sh
#
# Secretos (nunca en el repo): DB_PASSWORD, RABBITMQ_PASSWORD, KAFKA_UI_PASSWORD.
# Se toman de la variable de entorno, si no del deploy/azure/.env de un despliegue
# anterior, y si no se piden con `read -s` (Enter = generar una aleatoria).
# De KAFKA_UI_PASSWORD el .env guarda solo el hash bcrypt (contrato de .env.ejemplo).
#
# Contrato con el resto de deploy/azure/: docker-compose.yml, Caddyfile, Dockerfile.servicio
# y rabbitmq/ (los copia tal cual) y las variables de .env.ejemplo (las genera este script).
# Ver deploy/azure/README.md para la arquitectura, costos y verificación.
# =============================================================================
set -euo pipefail

DIR_SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RAIZ_REPO="$(cd "${DIR_SCRIPT}/../.." && pwd)"

# ---------------------------------------------------------------------------
# Configuración (todo se puede sobrescribir con variables de entorno)
# ---------------------------------------------------------------------------
SUSCRIPCION="${SUSCRIPCION:-}"
RG="${RG:-rg-areasverdes}"
UBICACION="${UBICACION:-}"
# Si UBICACION viene vacía se prueba en este orden (Azure for Students restringe regiones).
UBICACIONES_CANDIDATAS="${UBICACIONES_CANDIDATAS:-brazilsouth eastus2 eastus southcentralus centralus westus2 westus3 canadacentral}"

VM_NOMBRE="${VM_NOMBRE:-vm-areasverdes}"
VM_TAMANO="${VM_TAMANO:-Standard_B4ms}"
VM_IMAGEN="${VM_IMAGEN:-Canonical:ubuntu-24_04-lts:server:latest}"
VM_USUARIO="${VM_USUARIO:-azureuser}"
VM_DISCO_GB="${VM_DISCO_GB:-64}"
NSG_NOMBRE="${NSG_NOMBRE:-nsg-areasverdes}"
PIP_NOMBRE="${PIP_NOMBRE:-pip-areasverdes}"

PG_ADMIN="${PG_ADMIN:-areasadmin}"
PG_VERSION="${PG_VERSION:-16}"
PG_TIER="${PG_TIER:-Burstable}"
PG_SKU="${PG_SKU:-Standard_B1ms}"
PG_STORAGE_GB="${PG_STORAGE_GB:-32}"
# 1 = agrega también la IP pública de quien despliega al firewall de PostgreSQL (psql local).
PG_PERMITIR_IP_LOCAL="${PG_PERMITIR_IP_LOCAL:-0}"
DB_NOMBRE_AREAS="${DB_NOMBRE_AREAS:-areas_db}"
DB_NOMBRE_REPORTES="${DB_NOMBRE_REPORTES:-reportes_db}"

RABBITMQ_USER="${RABBITMQ_USER:-areasverdes}"
KAFKA_UI_USER="${KAFKA_UI_USER:-admin}"
CADDY_ACME_EMAIL="${CADDY_ACME_EMAIL:-}"   # opcional: correo para avisos de Let's Encrypt

# Entra External ID (valores públicos, no secretos).
ENTRA_TENANT_ID="${ENTRA_TENANT_ID:-5e8879be-9f66-466a-8706-2a4acaa1d3b4}"
ENTRA_SPA_CLIENT_ID="${ENTRA_SPA_CLIENT_ID:-6200423c-0411-4fa5-9c11-cdf38959e059}"
AZURE_API_CLIENT_ID="${AZURE_API_CLIENT_ID:-40ef3baa-b1f3-4edb-873f-2e39d821fa62}"
AZURE_ISSUER_URI="${AZURE_ISSUER_URI:-https://${ENTRA_TENANT_ID}.ciamlogin.com/${ENTRA_TENANT_ID}/v2.0}"

# Memoria de cada JVM (la VM corre 5 microservicios + 3 brokers + ZooKeeper + RabbitMQ).
# El porcentaje es sobre el mem_limit de cada contenedor (ver docker-compose.yml). Se deja en 60%
# para reservar memoria fuera del heap (metaspace, code cache, hilos, buffers de Kafka y RabbitMQ):
# si el total del proceso pasa el mem_limit, el cgroup mata el contenedor sin que actúe
# ExitOnOutOfMemoryError.
MS_JAVA_TOOL_OPTIONS="${MS_JAVA_TOOL_OPTIONS:--XX:MaxRAMPercentage=60 -XX:+ExitOnOutOfMemoryError}"
TZ_SERVICIOS="${TZ_SERVICIOS:-America/Santiago}"

DIR_REMOTO="${DIR_REMOTO:-/opt/areasverdes}"
COMPOSE_PROYECTO="${COMPOSE_PROYECTO:-areasverdes}"
COMPOSE_ARCHIVO="${COMPOSE_ARCHIVO:-deploy/azure/docker-compose.yml}"   # relativa a la raíz del repo
SERVICIO_CADDY="${SERVICIO_CADDY:-caddy}"
CADDY_IMAGEN="${CADDY_IMAGEN:-caddy:2.8.4}"   # la misma del compose (para caddy hash-password)
SERVICIO_RABBITMQ="${SERVICIO_RABBITMQ:-rabbitmq}"
RABBITMQ_ASEGURAR_USUARIO="${RABBITMQ_ASEGURAR_USUARIO:-1}"
SEMBRAR_AREAS="${SEMBRAR_AREAS:-1}"         # 1 = carga data.sql de ms-areas si areas_verdes está vacía
OMITIR_BUILD="${OMITIR_BUILD:-0}"           # 1 = usar jars y dist ya compilados
ESPERA_MAX_SEG="${ESPERA_MAX_SEG:-900}"
ACTUALIZAR_REDIRECT_ENTRA="${ACTUALIZAR_REDIRECT_ENTRA:-1}"

SSH_CLAVE="${SSH_CLAVE:-}"                   # clave privada; vacío = ~/.ssh/id_ed25519 o id_rsa
KNOWN_HOSTS="${KNOWN_HOSTS:-${HOME}/.ssh/known_hosts_areasverdes}"

ARCHIVO_ENV="${DIR_SCRIPT}/.env"
MICROSERVICIOS=(ms-reportes ms-areas ms-rabbit-admin ms-metricas ms-kafka-admin)

# ---------------------------------------------------------------------------
# Utilidades
# ---------------------------------------------------------------------------
PASO=0
TOTAL_PASOS=17
paso()  { PASO=$((PASO + 1)); printf '\n\033[1;32m==> [%d/%d] %s\033[0m\n' "$PASO" "$TOTAL_PASOS" "$*"; }
info()  { printf '    %s\n' "$*"; }
aviso() { printf '\033[1;33m[AVISO]\033[0m %s\n' "$*" >&2; }
error() { printf '\033[1;31m[ERROR]\033[0m %s\n' "$*" >&2; exit 1; }

DIR_TMP="$(mktemp -d)"
ENV_PROD_TS="${RAIZ_REPO}/frontend/src/environments/environment.prod.ts"
trap 'rm -rf "${DIR_TMP}"' EXIT

requerir() {
  local cmd
  for cmd in "$@"; do
    command -v "$cmd" >/dev/null 2>&1 || error "Falta '$cmd' en el PATH."
  done
}

# Lee KEY='valor' de un .env generado por este script (sin hacer `source`).
leer_env() {
  local clave="$1"
  [[ -f "${ARCHIVO_ENV}" ]] || return 0
  sed -n "s/^${clave}='\\(.*\\)'\$/\\1/p" "${ARCHIVO_ENV}" | tail -n 1
}

generar_clave() {
  # Alfanumérica (segura en URLs AMQP, JDBC y .env) con mayúscula, minúscula y dígito.
  local clave=""
  while :; do
    clave="$(openssl rand -base64 48 | tr -dc 'A-Za-z0-9' | head -c 24)"
    if [[ ${#clave} -eq 24 && "$clave" =~ [A-Z] && "$clave" =~ [a-z] && "$clave" =~ [0-9] ]]; then
      printf '%s' "$clave"
      return 0
    fi
  done
}

# obtener_secreto VARIABLE "descripción" "regex de validación" "mensaje si no valida"
# Deja en SECRETO_ORIGEN de dónde salió el valor.
SECRETO_ORIGEN=""
obtener_secreto() {
  local var="$1" desc="$2" regex="$3" ayuda="$4" valor origen
  valor="${!var:-}"
  origen="variable de entorno"
  if [[ -z "$valor" ]]; then
    valor="$(leer_env "$var")"
    origen="deploy/azure/.env existente"
  fi
  if [[ -z "$valor" && -t 0 ]]; then
    read -r -s -p "    ${desc} (Enter = generar una aleatoria): " valor
    echo
    origen="ingresada"
  fi
  if [[ -z "$valor" ]]; then
    valor="$(generar_clave)"
    origen="generada"
  fi
  [[ "$valor" =~ $regex ]] || error "${var}: ${ayuda}"
  printf -v "$var" '%s' "$valor"
  export "${var?}"
  SECRETO_ORIGEN="$origen"
  info "${var}: ${origen}"
}

clave_postgres_valida() {
  # Azure: 8-128 caracteres y al menos 3 de 4 categorías (mayúsculas, minúsculas, dígitos, símbolos).
  local c="$1" n=0
  [[ ${#c} -ge 8 && ${#c} -le 128 ]] || return 1
  [[ "$c" =~ [A-Z] ]] && n=$((n + 1))
  [[ "$c" =~ [a-z] ]] && n=$((n + 1))
  [[ "$c" =~ [0-9] ]] && n=$((n + 1))
  [[ "$c" =~ [^A-Za-z0-9] ]] && n=$((n + 1))
  [[ $n -ge 3 ]]
}

# Ejecuta un comando az de creación; si Azure lo rechaza por política/región, sugiere otra.
az_crear() {
  local salida
  if ! salida="$("$@" 2>&1)"; then
    printf '%s\n' "$salida" >&2
    if grep -qiE 'RequestDisallowedByPolicy|LocationIsOfferRestricted|not allowed|NoRegisteredProviderFound|SkuNotAvailable|RegionDoesNotAllowProvisioning|not available in (the )?(location|region)' <<<"$salida"; then
      aviso "Azure rechazó la región '${UBICACION}' para este recurso (política de la suscripción o SKU no disponible)."
      aviso "Regiones permitidas por política (si la hay): ${REGIONES_POLITICA:-desconocidas}"
      aviso "Borrá el grupo vacío si hace falta (./deploy/azure/destruir.sh) y probá: UBICACION=eastus2 ./deploy/azure/desplegar.sh"
    fi
    error "Falló: $*"
  fi
}

ssh_vm() {
  ssh "${SSH_OPCIONES[@]}" "${VM_USUARIO}@${DOMINIO}" "$@"
}

# ---------------------------------------------------------------------------
# 1. Herramientas locales
# ---------------------------------------------------------------------------
paso "Verificando herramientas locales"
requerir az ssh curl openssl tar
if [[ "${OMITIR_BUILD}" != "1" ]]; then
  requerir mvn java npm node
fi

if [[ -z "${SSH_CLAVE}" ]]; then
  if [[ -f "${HOME}/.ssh/id_ed25519" ]]; then
    SSH_CLAVE="${HOME}/.ssh/id_ed25519"
  elif [[ -f "${HOME}/.ssh/id_rsa" ]]; then
    SSH_CLAVE="${HOME}/.ssh/id_rsa"
  else
    SSH_CLAVE="${HOME}/.ssh/id_ed25519_areasverdes"
    if [[ ! -f "${SSH_CLAVE}" ]]; then
      info "No hay clave SSH: generando ${SSH_CLAVE} (ed25519, sin passphrase)"
      mkdir -p "${HOME}/.ssh" && chmod 700 "${HOME}/.ssh"
      ssh-keygen -q -t ed25519 -N "" -C "areasverdes-deploy" -f "${SSH_CLAVE}"
    fi
  fi
fi
[[ -f "${SSH_CLAVE}.pub" ]] || error "No existe la clave pública ${SSH_CLAVE}.pub"
info "Clave SSH: ${SSH_CLAVE}"
SSH_OPCIONES=(-i "${SSH_CLAVE}" -o IdentitiesOnly=yes -o StrictHostKeyChecking=accept-new
  -o UserKnownHostsFile="${KNOWN_HOSTS}" -o ConnectTimeout=15 -o ServerAliveInterval=30)

# ---------------------------------------------------------------------------
# 2. Sesión y suscripción de Azure
# ---------------------------------------------------------------------------
paso "Verificando sesión de Azure CLI"
az account show -o none 2>/dev/null || error "No hay sesión de Azure CLI. Ejecutá 'az login' y volvé a intentar."
if [[ -n "${SUSCRIPCION}" ]]; then
  az account set --subscription "${SUSCRIPCION}" || error "No se pudo seleccionar la suscripción '${SUSCRIPCION}'."
fi
SUB_ID="$(az account show --query id -o tsv)"
SUB_NOMBRE="$(az account show --query name -o tsv)"
TENANT_SESION="$(az account show --query tenantId -o tsv)"
info "Suscripción: ${SUB_NOMBRE} (${SUB_ID})"
# Sufijo estable por suscripción: nombres únicos globales (PostgreSQL y etiqueta DNS) e idempotentes.
SUFIJO="$(printf '%s' "${SUB_ID}" | openssl dgst -sha256 | awk '{print $NF}' | cut -c1-6)"
PG_SERVIDOR="${PG_SERVIDOR:-pg-areasverdes-${SUFIJO}}"
DNS_LABEL="${DNS_LABEL:-areasverdes-${SUFIJO}}"

# ---------------------------------------------------------------------------
# 3. Proveedores de recursos
# ---------------------------------------------------------------------------
paso "Registrando proveedores de recursos"
for ns in Microsoft.Compute Microsoft.Network Microsoft.DBforPostgreSQL; do
  estado="$(az provider show --namespace "$ns" --query registrationState -o tsv 2>/dev/null || echo NotRegistered)"
  if [[ "$estado" == "Registered" ]]; then
    info "$ns: Registered"
  else
    info "$ns: ${estado} -> registrando (puede tardar unos minutos)"
    az provider register --namespace "$ns" --wait -o none
  fi
done

# ---------------------------------------------------------------------------
# 4. Región
# ---------------------------------------------------------------------------
paso "Eligiendo región"
REGIONES_POLITICA="$(az policy assignment list --query "[].parameters.listOfAllowedLocations.value[]" -o tsv 2>/dev/null | sort -u | tr '\n' ' ' || true)"
[[ -n "${REGIONES_POLITICA// /}" ]] && info "Regiones permitidas por política: ${REGIONES_POLITICA}"

region_sirve() {
  local loc="$1" restr cuenta
  if [[ -n "${REGIONES_POLITICA// /}" ]] && ! grep -qw "$loc" <<<"${REGIONES_POLITICA}"; then
    return 1
  fi
  # PostgreSQL Flexible: la región debe ofrecer el SKU para esta suscripción.
  az postgres flexible-server list-skus --location "$loc" -o json 2>/dev/null | grep -q "${PG_SKU}" || return 1
  # VM: el tamaño debe existir y no estar restringido (NotAvailableForSubscription).
  cuenta="$(az vm list-skus --location "$loc" --resource-type virtualMachines --size "${VM_TAMANO}" \
    --query "length([?name=='${VM_TAMANO}'])" -o tsv 2>/dev/null || echo 0)"
  [[ "${cuenta:-0}" -ge 1 ]] || return 1
  restr="$(az vm list-skus --location "$loc" --resource-type virtualMachines --size "${VM_TAMANO}" \
    --query "[?name=='${VM_TAMANO}'].restrictions[].reasonCode" -o tsv 2>/dev/null || true)"
  [[ -z "$restr" ]]
}

if [[ "$(az group exists --name "${RG}")" == "true" ]]; then
  UBICACION_RG="$(az group show --name "${RG}" --query location -o tsv)"
  if [[ -n "${UBICACION}" && "${UBICACION}" != "${UBICACION_RG}" ]]; then
    aviso "El grupo ${RG} ya existe en ${UBICACION_RG}; se usa esa región (no ${UBICACION})."
  fi
  UBICACION="${UBICACION_RG}"
  info "Grupo existente: región ${UBICACION}"
elif [[ -n "${UBICACION}" ]]; then
  region_sirve "${UBICACION}" || error "La región '${UBICACION}' no ofrece ${PG_SKU} (PostgreSQL) o ${VM_TAMANO} (VM) para esta suscripción, o la política no la permite. Probá otra: UBICACION=eastus2 (permitidas: ${REGIONES_POLITICA:-ver portal > Policy})."
  info "Región indicada: ${UBICACION}"
else
  for loc in ${UBICACIONES_CANDIDATAS}; do
    info "Probando ${loc}..."
    if region_sirve "$loc"; then UBICACION="$loc"; break; fi
  done
  [[ -n "${UBICACION}" ]] || error "Ninguna región candidata (${UBICACIONES_CANDIDATAS}) sirve. Definí UBICACION=<región> (permitidas: ${REGIONES_POLITICA:-ver portal > Policy})."
  info "Región elegida: ${UBICACION}"
fi

DOMINIO="${DNS_LABEL}.${UBICACION}.cloudapp.azure.com"
info "Dominio: https://${DOMINIO}"

# ---------------------------------------------------------------------------
# 5. Secretos
# ---------------------------------------------------------------------------
paso "Secretos (no se guardan en el repo)"
DB_PASSWORD="${DB_PASSWORD:-}"
RABBITMQ_PASSWORD="${RABBITMQ_PASSWORD:-}"
KAFKA_UI_PASSWORD="${KAFKA_UI_PASSWORD:-}"
obtener_secreto DB_PASSWORD "Contraseña del administrador de PostgreSQL (${PG_ADMIN})" \
  "^[^\$'\"\\\\[:space:]]+\$" "no puede contener espacios, comillas, '\$' ni '\\'."
clave_postgres_valida "${DB_PASSWORD}" || error "DB_PASSWORD: Azure exige 8-128 caracteres y 3 de 4 categorías (mayúsculas, minúsculas, dígitos, símbolos)."
obtener_secreto RABBITMQ_PASSWORD "Contraseña de RabbitMQ (${RABBITMQ_USER})" \
  '^[A-Za-z0-9._~-]{12,}$' "mínimo 12 caracteres, solo letras, dígitos y . _ ~ - (va dentro de la URL AMQP)."
# Kafka UI: si no se pasa una clave nueva y ya hay hash en el .env, se conserva el hash.
KAFKA_UI_PASSWORD_HASH="$(leer_env KAFKA_UI_PASSWORD_HASH)"
KAFKA_UI_CLAVE_GENERADA=0
if [[ -n "${KAFKA_UI_PASSWORD}" || "${KAFKA_UI_PASSWORD_HASH}" != \$2* ]]; then
  KAFKA_UI_PASSWORD_HASH=""
  obtener_secreto KAFKA_UI_PASSWORD "Contraseña de Kafka UI (${KAFKA_UI_USER})" \
    "^[^\$'\"\\\\[:space:]]{12,}\$" "mínimo 12 caracteres, sin espacios, comillas, '\$' ni '\\'."
  if [[ "${SECRETO_ORIGEN}" == "generada" ]]; then KAFKA_UI_CLAVE_GENERADA=1; fi
else
  info "KAFKA_UI_PASSWORD: se conserva el hash del .env existente"
fi

# ---------------------------------------------------------------------------
# 6. Compilación local (antes de crear recursos: si falla, no se gasta crédito)
# ---------------------------------------------------------------------------
paso "Compilando microservicios y frontend"
if [[ "${OMITIR_BUILD}" == "1" ]]; then
  info "OMITIR_BUILD=1: se usan los artefactos existentes"
else
  for ms in "${MICROSERVICIOS[@]}"; do
    info "mvn package: ${ms}"
    (cd "${RAIZ_REPO}/${ms}" && mvn -q -B package -DskipTests)
  done

  # environment.prod.ts arma las URLs con window.location.origin (/svc/<servicio>/api):
  # el mismo build sirve para cualquier dominio. Si volviera a traer marcadores, se aborta.
  if grep -q 'REEMPLAZAR' "${ENV_PROD_TS}"; then
    grep -n 'REEMPLAZAR' "${ENV_PROD_TS}" >&2
    error "environment.prod.ts tiene marcadores REEMPLAZAR: debe usar window.location.origin."
  fi
  (
    cd "${RAIZ_REPO}/frontend"
    [[ -d node_modules ]] || npm ci --no-audit --no-fund
    npx --no-install ng build --configuration production
  )
fi
for ms in "${MICROSERVICIOS[@]}"; do
  [[ -f "${RAIZ_REPO}/${ms}/target/${ms}-0.0.1-SNAPSHOT.jar" ]] || error "Falta ${ms}/target/${ms}-0.0.1-SNAPSHOT.jar"
done
[[ -f "${RAIZ_REPO}/frontend/dist/frontend/browser/index.html" ]] || error "Falta frontend/dist/frontend/browser/index.html"
if [[ "${OMITIR_BUILD}" == "1" ]] && grep -rqs 'REEMPLAZAR' "${RAIZ_REPO}/frontend/dist/frontend/browser"; then
  error "El dist existente se compiló con marcadores REEMPLAZAR; ejecutá sin OMITIR_BUILD=1."
fi
for f in deploy/azure/Caddyfile deploy/azure/Dockerfile.servicio deploy/azure/Dockerfile.servicio.dockerignore deploy/azure/rabbitmq; do
  [[ -e "${RAIZ_REPO}/${f}" ]] || error "Falta ${f} (parte del despliegue en deploy/azure/)."
done

[[ -f "${RAIZ_REPO}/${COMPOSE_ARCHIVO}" ]] || error "No existe ${COMPOSE_ARCHIVO} (COMPOSE_ARCHIVO, relativa a la raíz del repo)."
info "Compose: ${COMPOSE_ARCHIVO}"

# ---------------------------------------------------------------------------
# 7. Grupo de recursos
# ---------------------------------------------------------------------------
paso "Grupo de recursos ${RG}"
if [[ "$(az group exists --name "${RG}")" == "true" ]]; then
  info "Ya existe"
else
  az_crear az group create --name "${RG}" --location "${UBICACION}" --tags proyecto=areasverdes curso=DSY1107 -o none
  info "Creado en ${UBICACION}"
fi

# ---------------------------------------------------------------------------
# 8. NSG: 22 solo desde la IP de quien despliega, 80 y 443 abiertos
# ---------------------------------------------------------------------------
paso "Grupo de seguridad de red ${NSG_NOMBRE}"
# -4: en redes dual-stack ifconfig.me puede responder con la IPv6; la regla NSG y el firewall
# de PostgreSQL necesitan la IPv4.
IP_LOCAL="$(curl -4 -fsS --max-time 10 https://ifconfig.me 2>/dev/null || curl -4 -fsS --max-time 10 https://api.ipify.org)"
[[ "${IP_LOCAL}" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]] || error "No se pudo obtener la IP pública IPv4 local (obtenido: '${IP_LOCAL}')."
info "IP pública local: ${IP_LOCAL}"
if ! az network nsg show -g "${RG}" -n "${NSG_NOMBRE}" -o none 2>/dev/null; then
  az_crear az network nsg create -g "${RG}" -n "${NSG_NOMBRE}" -l "${UBICACION}" -o none
fi
regla_nsg() {
  local nombre="$1" prioridad="$2" puerto="$3" origen="$4"
  if az network nsg rule show -g "${RG}" --nsg-name "${NSG_NOMBRE}" -n "$nombre" -o none 2>/dev/null; then
    az network nsg rule update -g "${RG}" --nsg-name "${NSG_NOMBRE}" -n "$nombre" \
      --priority "$prioridad" --source-address-prefixes "$origen" --destination-port-ranges "$puerto" \
      --access Allow --protocol Tcp --direction Inbound -o none
  else
    az network nsg rule create -g "${RG}" --nsg-name "${NSG_NOMBRE}" -n "$nombre" \
      --priority "$prioridad" --source-address-prefixes "$origen" --destination-port-ranges "$puerto" \
      --access Allow --protocol Tcp --direction Inbound -o none
  fi
  info "Regla ${nombre}: TCP ${puerto} desde ${origen}"
}
regla_nsg permitir-ssh   1000 22  "${IP_LOCAL}/32"
regla_nsg permitir-http  1010 80  '*'
regla_nsg permitir-https 1020 443 '*'

# ---------------------------------------------------------------------------
# 9. VM
# ---------------------------------------------------------------------------
paso "Máquina virtual ${VM_NOMBRE} (${VM_TAMANO})"
if az vm show -g "${RG}" -n "${VM_NOMBRE}" -o none 2>/dev/null; then
  estado_vm="$(az vm get-instance-view -g "${RG}" -n "${VM_NOMBRE}" \
    --query "instanceView.statuses[?starts_with(code,'PowerState/')].code | [0]" -o tsv)"
  info "Ya existe (${estado_vm})"
  if [[ "${estado_vm}" != "PowerState/running" ]]; then
    info "Encendiendo la VM..."
    az vm start -g "${RG}" -n "${VM_NOMBRE}" -o none
  fi
  if az network public-ip show -g "${RG}" -n "${PIP_NOMBRE}" -o none 2>/dev/null; then
    az network public-ip update -g "${RG}" -n "${PIP_NOMBRE}" --dns-name "${DNS_LABEL}" -o none
  fi
else
  info "Creando VM (unos 2-3 minutos; cloud-init instala Docker después)..."
  az_crear az vm create -g "${RG}" -n "${VM_NOMBRE}" -l "${UBICACION}" \
    --image "${VM_IMAGEN}" --size "${VM_TAMANO}" \
    --admin-username "${VM_USUARIO}" --authentication-type ssh --ssh-key-values "${SSH_CLAVE}.pub" \
    --public-ip-address "${PIP_NOMBRE}" --public-ip-sku Standard --public-ip-address-dns-name "${DNS_LABEL}" \
    --nsg "${NSG_NOMBRE}" --os-disk-size-gb "${VM_DISCO_GB}" --storage-sku StandardSSD_LRS \
    --custom-data "${DIR_SCRIPT}/cloud-init.yml" --tags proyecto=areasverdes -o none
  # VM nueva = clave de host nueva: se olvida la de una VM anterior con el mismo nombre DNS.
  [[ -f "${KNOWN_HOSTS}" ]] && ssh-keygen -R "${DOMINIO}" -f "${KNOWN_HOSTS}" >/dev/null 2>&1 || true
fi
VM_IP="$(az network public-ip show -g "${RG}" -n "${PIP_NOMBRE}" --query ipAddress -o tsv)"
FQDN_REAL="$(az network public-ip show -g "${RG}" -n "${PIP_NOMBRE}" --query dnsSettings.fqdn -o tsv)"
[[ -n "${VM_IP}" ]] || error "La VM no tiene IP pública."
if [[ "${FQDN_REAL}" != "${DOMINIO}" ]]; then
  error "El FQDN de la IP pública (${FQDN_REAL:-ninguno}) no coincide con ${DOMINIO}. Caddy pedirá el certificado y Entra espera la Redirect URI para ${DOMINIO}; revisá DNS_LABEL."
fi
info "IP pública: ${VM_IP}  ·  FQDN: ${DOMINIO}"

# ---------------------------------------------------------------------------
# 10. PostgreSQL Flexible Server
# ---------------------------------------------------------------------------
paso "Azure Database for PostgreSQL ${PG_SERVIDOR}"
if az postgres flexible-server show -g "${RG}" -n "${PG_SERVIDOR}" -o none 2>/dev/null; then
  estado_pg="$(az postgres flexible-server show -g "${RG}" -n "${PG_SERVIDOR}" --query state -o tsv)"
  info "Ya existe (${estado_pg})"
  if [[ "${estado_pg}" == "Stopped" ]]; then
    info "Encendiendo PostgreSQL (unos minutos)..."
    az postgres flexible-server start -g "${RG}" -n "${PG_SERVIDOR}" -o none
  fi
  info "Se usa la DB_PASSWORD indicada/guardada (si no coincide: az postgres flexible-server update -g ${RG} -n ${PG_SERVIDOR} --admin-password ...)"
else
  info "Creando servidor (5-10 minutos)..."
  # --public-access None: acceso público SIN reglas; abajo se agrega solo la IP de la VM.
  az_crear az postgres flexible-server create -g "${RG}" -n "${PG_SERVIDOR}" -l "${UBICACION}" \
    --admin-user "${PG_ADMIN}" --admin-password "${DB_PASSWORD}" \
    --version "${PG_VERSION}" --tier "${PG_TIER}" --sku-name "${PG_SKU}" --storage-size "${PG_STORAGE_GB}" \
    --public-access None --high-availability Disabled --backup-retention 7 \
    --tags proyecto=areasverdes --yes -o none
fi
DB_HOST="$(az postgres flexible-server show -g "${RG}" -n "${PG_SERVIDOR}" --query fullyQualifiedDomainName -o tsv)"
info "Host: ${DB_HOST}"

regla_pg() {
  local nombre="$1" ip="$2"
  if az postgres flexible-server firewall-rule show -g "${RG}" --name "${PG_SERVIDOR}" --rule-name "$nombre" -o none 2>/dev/null; then
    az postgres flexible-server firewall-rule update -g "${RG}" --name "${PG_SERVIDOR}" --rule-name "$nombre" \
      --start-ip-address "$ip" --end-ip-address "$ip" -o none
  else
    az postgres flexible-server firewall-rule create -g "${RG}" --name "${PG_SERVIDOR}" --rule-name "$nombre" \
      --start-ip-address "$ip" --end-ip-address "$ip" -o none
  fi
  info "Firewall ${nombre}: ${ip}"
}
regla_pg permitir-vm "${VM_IP}"
if [[ "${PG_PERMITIR_IP_LOCAL}" == "1" ]]; then
  regla_pg permitir-despliegue "${IP_LOCAL}"
elif az postgres flexible-server firewall-rule show -g "${RG}" --name "${PG_SERVIDOR}" --rule-name permitir-despliegue -o none 2>/dev/null; then
  az postgres flexible-server firewall-rule delete -g "${RG}" --name "${PG_SERVIDOR}" --rule-name permitir-despliegue --yes -o none
  info "Firewall permitir-despliegue: eliminada (PG_PERMITIR_IP_LOCAL=0)"
fi

for base in "${DB_NOMBRE_AREAS}" "${DB_NOMBRE_REPORTES}"; do
  if az postgres flexible-server db show -g "${RG}" --server-name "${PG_SERVIDOR}" --database-name "$base" -o none 2>/dev/null; then
    info "Base ${base}: ya existe"
  else
    az postgres flexible-server db create -g "${RG}" --server-name "${PG_SERVIDOR}" --database-name "$base" -o none
    info "Base ${base}: creada"
  fi
done

# ---------------------------------------------------------------------------
# 11. Esperar SSH y cloud-init (Docker)
# ---------------------------------------------------------------------------
paso "Esperando SSH y cloud-init en la VM"
for intento in $(seq 1 40); do
  if ssh_vm true 2>/dev/null; then break; fi
  [[ $intento -eq 40 ]] && error "La VM no responde por SSH (¿cambió tu IP? vuelve a ejecutar para actualizar la regla permitir-ssh)."
  sleep 10
done
# exit 2 = terminó con advertencias recuperables (versiones nuevas de cloud-init): se acepta.
ssh_vm 'sudo cloud-init status --wait >/dev/null; c=$?; [ $c -eq 0 ] || [ $c -eq 2 ]' \
  || error "cloud-init falló. Revisá: ssh ${VM_USUARIO}@${DOMINIO} 'sudo tail -n 100 /var/log/cloud-init-output.log'"
ssh_vm 'docker info >/dev/null 2>&1 && docker compose version' \
  || error "Docker no quedó disponible para ${VM_USUARIO} en la VM (revisá /var/log/cloud-init-output.log)."

# ---------------------------------------------------------------------------
# 12. Generar deploy/azure/.env
# ---------------------------------------------------------------------------
paso "Generando deploy/azure/.env"
# Hash bcrypt de la clave de Kafka UI para el basic_auth de Caddy (la clave va por stdin,
# nunca por argumentos; el .env guarda solo el hash).
if [[ -z "${KAFKA_UI_PASSWORD_HASH}" ]]; then
  # shellcheck disable=SC2029
  KAFKA_UI_PASSWORD_HASH="$(printf '%s\n%s\n' "${KAFKA_UI_PASSWORD}" "${KAFKA_UI_PASSWORD}" \
    | ssh_vm "docker run --rm -i '${CADDY_IMAGEN}' caddy hash-password" | tail -n 1 | tr -d '\r')"
fi
[[ "${KAFKA_UI_PASSWORD_HASH}" == \$2* ]] || error "No se pudo generar el hash bcrypt de KAFKA_UI_PASSWORD."

umask 077
{
  echo "# Generado por deploy/azure/desplegar.sh el $(date -u +%Y-%m-%dT%H:%M:%SZ). NO VERSIONAR: contiene secretos."
  echo "# Mismas variables que deploy/azure/.env.ejemplo. Valores entre comillas simples: docker"
  echo "# compose los toma literales (el hash bcrypt lleva '\$')."
  echo "DOMINIO='${DOMINIO}'"
  echo "CADDY_ACME_EMAIL='${CADDY_ACME_EMAIL}'"
  echo
  echo "# Entra External ID (valores públicos)"
  echo "AZURE_ISSUER_URI='${AZURE_ISSUER_URI}'"
  echo "AZURE_API_CLIENT_ID='${AZURE_API_CLIENT_ID}'"
  echo
  echo "# PostgreSQL Flexible Server (perfil prod de ms-areas y ms-reportes)"
  echo "DB_HOST='${DB_HOST}'"
  echo "DB_PORT='5432'"
  echo "DB_USER='${PG_ADMIN}'"
  echo "DB_PASSWORD='${DB_PASSWORD}'"
  echo "DB_SSLMODE='require'"
  echo "DB_NAME_AREAS='${DB_NOMBRE_AREAS}'"
  echo "DB_NAME_REPORTES='${DB_NOMBRE_REPORTES}'"
  echo
  echo "# RabbitMQ (usuario propio, no guest)"
  echo "RABBITMQ_USER='${RABBITMQ_USER}'"
  echo "RABBITMQ_PASSWORD='${RABBITMQ_PASSWORD}'"
  echo
  echo "# Kafka UI en https://${DOMINIO}/kafka-ui/ (basic auth en Caddy; solo el hash)"
  echo "KAFKA_UI_USER='${KAFKA_UI_USER}'"
  echo "KAFKA_UI_PASSWORD_HASH='${KAFKA_UI_PASSWORD_HASH}'"
  echo
  echo "# JVM y zona horaria de los microservicios"
  echo "MS_JAVA_TOOL_OPTIONS='${MS_JAVA_TOOL_OPTIONS}'"
  echo "TZ='${TZ_SERVICIOS}'"
} > "${DIR_TMP}/env"
mv "${DIR_TMP}/env" "${ARCHIVO_ENV}"
chmod 600 "${ARCHIVO_ENV}"
umask 022
info "Escrito ${ARCHIVO_ENV} (permisos 600)"
# Que nunca termine en un commit: si el .gitignore no lo cubre, se excluye localmente.
if git -C "${RAIZ_REPO}" rev-parse --git-dir >/dev/null 2>&1 \
   && ! git -C "${RAIZ_REPO}" check-ignore -q "deploy/azure/.env"; then
  echo "deploy/azure/.env" >> "$(git -C "${RAIZ_REPO}" rev-parse --git-path info/exclude)"
  aviso "deploy/azure/.env no estaba en .gitignore: se agregó a .git/info/exclude (agregalo también al .gitignore)."
fi

# ---------------------------------------------------------------------------
# 13. Copiar artefactos a la VM (el repo es privado: la VM no clona)
# ---------------------------------------------------------------------------
paso "Copiando artefactos a ${DIR_REMOTO}"
# Solo lo necesario de deploy/azure/ (nada de *.pem, *.key, .despliegue/ ni *.tar.gz que puedan
# quedar en ese directorio).
ARCHIVOS=(
  deploy/azure/Caddyfile deploy/azure/Dockerfile.servicio deploy/azure/Dockerfile.servicio.dockerignore
  deploy/azure/rabbitmq deploy/azure/.env
  scripts/kafka rabbitmq frontend/dist/frontend/browser "${COMPOSE_ARCHIVO}"
)
for ms in "${MICROSERVICIOS[@]}"; do
  ARCHIVOS+=("${ms}/target/${ms}-0.0.1-SNAPSHOT.jar")
done
TAR_OPCIONES=()
if tar --version 2>/dev/null | grep -qi bsdtar; then
  TAR_OPCIONES=(--no-mac-metadata)   # macOS: sin archivos ._ ni atributos extendidos
fi
# Se arma en un directorio temporal del usuario en la VM (/opt es de root) y se sincroniza con
# --delete, así no quedan archivos viejos del dist ni jars de despliegues anteriores.
# shellcheck disable=SC2016
STAGING='$HOME/.areasverdes-nuevo'
# shellcheck disable=SC2029  # DIR_REMOTO se expande a propósito en el cliente.
ssh_vm "rm -rf \"${STAGING}\" && mkdir -p \"${STAGING}\""
(
  cd "${RAIZ_REPO}"
  COPYFILE_DISABLE=1 tar ${TAR_OPCIONES[@]+"${TAR_OPCIONES[@]}"} -czf - \
    --exclude '.DS_Store' --exclude 'deploy/azure/desplegar.sh' --exclude 'deploy/azure/apagar.sh' \
    --exclude 'deploy/azure/destruir.sh' "${ARCHIVOS[@]}"
) | ssh_vm "tar --warning=no-unknown-keyword -xzf - -C \"${STAGING}\""
# shellcheck disable=SC2029
ssh_vm "rsync -a --delete \"${STAGING}/\" '${DIR_REMOTO}/' && rm -rf \"${STAGING}\" && chmod 600 '${DIR_REMOTO}/deploy/azure/.env'"
info "Copiado: deploy/azure/ (compose, Caddyfile, Dockerfile.servicio, rabbitmq/, .env), jars, dist, scripts/kafka, rabbitmq/"

# ---------------------------------------------------------------------------
# 14. RabbitMQ y docker compose up
# ---------------------------------------------------------------------------
paso "RabbitMQ (usuario propio) y docker compose up -d --build"
EN_DIR="cd '${DIR_REMOTO}'"
DC="docker compose -p '${COMPOSE_PROYECTO}' -f '${COMPOSE_ARCHIVO}' --env-file deploy/azure/.env"
# shellcheck disable=SC2029
ssh_vm "${EN_DIR} && ${DC} config -q" || error "docker compose config falló en la VM (variables faltantes o sintaxis)."

# Primero solo RabbitMQ: RABBITMQ_DEFAULT_USER/PASS actúan únicamente con el volumen vacío, así
# que si la clave cambió en un redespliegue se aplica ANTES de que rabbitmq-init y los
# microservicios intenten autenticarse con ella.
# shellcheck disable=SC2029
if [[ "${RABBITMQ_ASEGURAR_USUARIO}" == "1" ]] \
   && ssh_vm "${EN_DIR} && ${DC} config --services | grep -qx '${SERVICIO_RABBITMQ}'"; then
  # Idempotente: crea o actualiza el usuario, sus permisos y quita guest si existiera.
  # La clave viaja por stdin, no por argumentos.
  # shellcheck disable=SC2029
  ssh_vm "${EN_DIR} && ${DC} up -d --wait '${SERVICIO_RABBITMQ}'" \
    || error "RabbitMQ no quedó sano (ver: ${DC} logs ${SERVICIO_RABBITMQ})."
  RMQ="${DC} exec -T '${SERVICIO_RABBITMQ}'"
  # shellcheck disable=SC2029
  ssh_vm "set -e; ${EN_DIR}
    for i in \$(seq 1 40); do ${RMQ} rabbitmq-diagnostics -q ping >/dev/null 2>&1 && break; sleep 5; done
    set -a; . deploy/azure/.env; set +a
    if ${RMQ} rabbitmqctl -q list_users | awk '{print \$1}' | grep -qx \"\$RABBITMQ_USER\"; then
      printf '%s' \"\$RABBITMQ_PASSWORD\" | ${RMQ} rabbitmqctl -q change_password \"\$RABBITMQ_USER\" >/dev/null
    else
      printf '%s' \"\$RABBITMQ_PASSWORD\" | ${RMQ} rabbitmqctl -q add_user \"\$RABBITMQ_USER\" >/dev/null
    fi
    ${RMQ} rabbitmqctl -q set_user_tags \"\$RABBITMQ_USER\" administrator >/dev/null
    ${RMQ} rabbitmqctl -q set_permissions -p / \"\$RABBITMQ_USER\" '.*' '.*' '.*' >/dev/null
    if [ \"\$RABBITMQ_USER\" != guest ]; then ${RMQ} rabbitmqctl -q delete_user guest >/dev/null 2>&1 || true; fi" \
    && info "Usuario RabbitMQ '${RABBITMQ_USER}' asegurado (clave y permisos; sin guest)" \
    || aviso "No se pudo asegurar el usuario de RabbitMQ (revisá los logs de ${SERVICIO_RABBITMQ})."
fi

# shellcheck disable=SC2029
ssh_vm "${EN_DIR} && ${DC} up -d --build --remove-orphans" \
  || error "docker compose up falló (¿kafka-init o rabbitmq-init terminaron con error? ver '${DC} ps -a')."
# El Caddyfile y el dist se reemplazaron: Caddy debe volver a montarlos.
# shellcheck disable=SC2029
if ssh_vm "${EN_DIR} && ${DC} config --services | grep -qx '${SERVICIO_CADDY}'"; then
  ssh_vm "${EN_DIR} && ${DC} restart '${SERVICIO_CADDY}' >/dev/null"
fi

# ---------------------------------------------------------------------------
# 15. Espera de healthchecks
# ---------------------------------------------------------------------------
paso "Esperando healthchecks"
info "Esperando contenedores sanos (máx. ${ESPERA_MAX_SEG} s)..."
# shellcheck disable=SC2029
ssh_vm "cd '${DIR_REMOTO}' && ESPERA='${ESPERA_MAX_SEG}' DC_ARGS=\"-p ${COMPOSE_PROYECTO} -f ${COMPOSE_ARCHIVO} --env-file deploy/azure/.env\" bash -s" <<'REMOTO' \
  || error "Hay contenedores que no quedaron sanos. Logs: ssh ... 'cd /opt/areasverdes && docker compose -p areasverdes -f <compose> logs --tail=200 <servicio>'"
set -u
# shellcheck disable=SC2086
dc() { docker compose ${DC_ARGS} "$@"; }
limite=$(( $(date +%s) + ESPERA ))
while :; do
  pendientes=""; fallidos=""
  while IFS='|' read -r svc estado salud codigo; do
    [ -z "$svc" ] && continue
    case "$estado" in
      running)
        case "$salud" in ""|healthy) ;; *) pendientes="$pendientes $svc($salud)";; esac ;;
      exited)
        case "$svc" in
          *init*) [ "$codigo" = "0" ] || fallidos="$fallidos $svc(exit $codigo)";;
          *) fallidos="$fallidos $svc(exit $codigo)";;
        esac ;;
      *) pendientes="$pendientes $svc($estado)";;
    esac
  done < <(dc ps -a --format '{{.Service}}|{{.State}}|{{.Health}}|{{.ExitCode}}')
  if [ -n "$fallidos" ]; then
    echo "    Contenedores detenidos con error:$fallidos"
    dc ps -a
    exit 1
  fi
  if [ -z "$pendientes" ]; then
    echo "    Todos los contenedores están sanos"
    dc ps -a --format 'table {{.Service}}\t{{.State}}\t{{.Health}}'
    exit 0
  fi
  if [ "$(date +%s)" -ge "$limite" ]; then
    echo "    Tiempo agotado. Pendientes:$pendientes"
    dc ps -a
    exit 1
  fi
  echo "    Pendientes:$pendientes"
  sleep 15
done
REMOTO

# ---------------------------------------------------------------------------
# 16. Datos semilla de áreas (los mismos del perfil local, solo si la tabla está vacía)
# ---------------------------------------------------------------------------
paso "Datos semilla de áreas verdes"
DATA_SQL="${RAIZ_REPO}/ms-areas/src/main/resources/data.sql"
if [[ "${SEMBRAR_AREAS}" != "1" ]]; then
  info "SEMBRAR_AREAS=0: se omite (crear áreas desde el Panel Admin)"
elif [[ ! -f "${DATA_SQL}" ]]; then
  info "No hay ${DATA_SQL}: crear áreas desde el Panel Admin"
else
  # La tabla la crea Hibernate (ddl-auto=update) al arrancar ms-areas; se espera hasta que exista.
  # PGPASSWORD se lee del .env de la VM y pasa por entorno (no por argumentos).
  # shellcheck disable=SC2016
  PSQL_REMOTO='cd '"'${DIR_REMOTO}'"' && set -a && . deploy/azure/.env && set +a && PGPASSWORD="$DB_PASSWORD" docker run --rm -i -e PGPASSWORD postgres:16-alpine psql "host=$DB_HOST port=$DB_PORT dbname=$DB_NAME_AREAS user=$DB_USER sslmode=require" -v ON_ERROR_STOP=1 -q'
  cantidad=""
  for _ in $(seq 1 12); do
    # shellcheck disable=SC2029
    cantidad="$(ssh_vm "${PSQL_REMOTO} -tA -c 'SELECT count(*) FROM areas_verdes'" 2>/dev/null </dev/null | tr -d '[:space:]' || true)"
    [[ "$cantidad" =~ ^[0-9]+$ ]] && break
    sleep 10
  done
  if [[ ! "$cantidad" =~ ^[0-9]+$ ]]; then
    aviso "No se pudo consultar areas_verdes (¿ms-areas no creó la tabla?). Crear áreas desde el Panel Admin."
  elif [[ "$cantidad" -gt 0 ]]; then
    info "areas_verdes ya tiene ${cantidad} filas: no se siembra"
  else
    # shellcheck disable=SC2029
    ssh_vm "${PSQL_REMOTO} -1 -f -" < "${DATA_SQL}" \
      && info "Cargado ms-areas/src/main/resources/data.sql (mismas áreas del perfil local)" \
      || aviso "Falló la carga de data.sql; crear áreas desde el Panel Admin."
  fi
fi

# ---------------------------------------------------------------------------
# 17. Verificación pública, Redirect URI de Entra y resumen
# ---------------------------------------------------------------------------
paso "Verificando https://${DOMINIO}"
codigo=""
for _ in $(seq 1 30); do
  codigo="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "https://${DOMINIO}/" || true)"
  [[ "$codigo" == "200" ]] && break
  sleep 10   # el primer arranque de Caddy pide el certificado a Let's Encrypt
done
if [[ "$codigo" == "200" ]]; then info "Frontend: 200"; else aviso "Frontend respondió '${codigo}' (¿certificado aún en emisión? ver logs de ${SERVICIO_CADDY})."; fi
for svc in reportes areas rabbit-admin metricas kafka-admin; do
  codigo="$(curl -s -o /dev/null -w '%{http_code}' --max-time 10 "https://${DOMINIO}/svc/${svc}/api/health" || true)"
  if [[ "$codigo" == "200" ]]; then info "/svc/${svc}/api/health: 200"; else aviso "/svc/${svc}/api/health respondió '${codigo}'"; fi
done

REDIRECT_OK=0
if [[ "${ACTUALIZAR_REDIRECT_ENTRA}" == "1" ]]; then
  # Solo funciona si la sesión de az está en el tenant de Entra External ID y tiene permisos
  # sobre la App Registration; en otro caso se omite sin fallar.
  if uris="$(az ad app show --id "${ENTRA_SPA_CLIENT_ID}" --query "spa.redirectUris" -o tsv 2>/dev/null)"; then
    if grep -qx "https://${DOMINIO}" <<<"$uris"; then
      REDIRECT_OK=1
      info "Redirect URI SPA ya registrada en la App Registration"
    else
      cuerpo="$( { printf '%s\n' "$uris"; echo "https://${DOMINIO}"; } | awk 'NF' | sort -u \
        | awk 'BEGIN{printf "{\"spa\":{\"redirectUris\":["} {printf "%s\"%s\"", (NR>1?",":""), $0} END{print "]}}"}')"
      if az rest --method PATCH \
           --uri "https://graph.microsoft.com/v1.0/applications(appId='${ENTRA_SPA_CLIENT_ID}')" \
           --headers "Content-Type=application/json" --body "$cuerpo" -o none 2>/dev/null; then
        REDIRECT_OK=1
        info "Redirect URI SPA https://${DOMINIO} agregada a la App Registration"
      fi
    fi
  fi
fi

SSH_CMD="ssh -i ${SSH_CLAVE} -o UserKnownHostsFile=${KNOWN_HOSTS} ${VM_USUARIO}@${DOMINIO}"
DC_LOCAL="cd ${DIR_REMOTO} && docker compose -p ${COMPOSE_PROYECTO} -f ${COMPOSE_ARCHIVO} --env-file deploy/azure/.env"
cat <<FIN

=============================================================================
 Despliegue listo:  https://${DOMINIO}
=============================================================================
 Región ${UBICACION} · VM ${VM_NOMBRE} (${VM_TAMANO}, ${VM_IP}) · PostgreSQL ${DB_HOST}
 Secretos en: ${ARCHIVO_ENV} (no versionar)

 Comandos útiles:
   Entrar a la VM:     ${SSH_CMD}
   Estado:             ${SSH_CMD} '${DC_LOCAL} ps -a'
   Logs de un servicio:${SSH_CMD} '${DC_LOCAL} logs -f --tail=200 ms-areas'
   kafka-init:         ${SSH_CMD} '${DC_LOCAL} ps -a kafka-init'   (debe decir Exited (0))
   Kafka UI:           https://${DOMINIO}/kafka-ui/ (basic auth, usuario ${KAFKA_UI_USER}, solo lectura)
   Túnel Kafka UI:     ssh -i ${SSH_CLAVE} -o UserKnownHostsFile=${KNOWN_HOSTS} -N -L 8090:127.0.0.1:8090 ${VM_USUARIO}@${DOMINIO}
                       y abrir http://localhost:8090/kafka-ui/
   Túnel RabbitMQ UI:  ssh -i ${SSH_CLAVE} -o UserKnownHostsFile=${KNOWN_HOSTS} -N -L 15672:127.0.0.1:15672 ${VM_USUARIO}@${DOMINIO}
   Apagar (ahorrar):   ./deploy/azure/apagar.sh
   Borrar todo:        ./deploy/azure/destruir.sh
FIN
if [[ "${KAFKA_UI_CLAVE_GENERADA}" == "1" ]]; then
  cat <<FIN

 Clave generada de Kafka UI (${KAFKA_UI_USER}): ${KAFKA_UI_PASSWORD}
 Guardala ahora: el .env solo conserva su hash bcrypt.
FIN
fi
if [[ "${REDIRECT_OK}" != "1" ]]; then
  cat <<FIN

 IMPORTANTE - Login con Entra External ID:
   Agregá https://${DOMINIO} como Redirect URI de plataforma "Single-page application"
   en la App Registration green-areas-management-frontend (client ID ${ENTRA_SPA_CLIENT_ID})
   del tenant de Entra External ID (${ENTRA_TENANT_ID}): Entra admin center > App registrations
   > Authentication > Add URI. Sin eso el login falla con AADSTS50011.
   (La sesión actual de az está en el tenant ${TENANT_SESION} y no pudo modificarla.)
FIN
fi
echo
