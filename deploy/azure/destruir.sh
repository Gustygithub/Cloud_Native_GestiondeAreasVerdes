#!/usr/bin/env bash
# =============================================================================
# Elimina TODO el despliegue de Áreas Verdes en Azure: borra el grupo de recursos
# (VM, disco, IP, NSG, red y PostgreSQL con sus bases areas_db y reportes_db).
# Es IRREVERSIBLE: los datos de PostgreSQL se pierden.
#
#   ./deploy/azure/destruir.sh
#   RG=otro-grupo ./deploy/azure/destruir.sh
#
# Pide escribir el nombre del grupo para confirmar. Sin terminal interactiva, exige
# CONFIRMAR_DESTRUIR=<nombre del grupo>.
# =============================================================================
set -euo pipefail

DIR_SCRIPT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SUSCRIPCION="${SUSCRIPCION:-}"
RG="${RG:-rg-areasverdes}"
KNOWN_HOSTS="${KNOWN_HOSTS:-${HOME}/.ssh/known_hosts_areasverdes}"
ARCHIVO_ENV="${DIR_SCRIPT}/.env"

info()  { printf '    %s\n' "$*"; }
error() { printf '\033[1;31m[ERROR]\033[0m %s\n' "$*" >&2; exit 1; }

command -v az >/dev/null 2>&1 || error "Falta Azure CLI (az)."
az account show -o none 2>/dev/null || error "No hay sesión de Azure CLI. Ejecutá 'az login'."
[[ -n "${SUSCRIPCION}" ]] && az account set --subscription "${SUSCRIPCION}"

if [[ "$(az group exists --name "${RG}")" != "true" ]]; then
  info "El grupo ${RG} no existe: nada que borrar."
  exit 0
fi

echo "Suscripción: $(az account show --query name -o tsv)"
echo "Se eliminarán estos recursos del grupo ${RG}:"
az resource list -g "${RG}" --query "[].{tipo:type, nombre:name}" -o table
echo
echo "ATENCIÓN: es irreversible. Se pierden la VM y las bases de PostgreSQL (areas_db, reportes_db)."

if [[ -t 0 ]]; then
  read -r -p "Para confirmar escribí el nombre del grupo (${RG}): " respuesta
else
  respuesta="${CONFIRMAR_DESTRUIR:-}"
fi
[[ "${respuesta}" == "${RG}" ]] || error "Confirmación incorrecta: no se borró nada."

info "Borrando ${RG} (puede tardar 5-15 minutos)..."
az group delete --name "${RG}" --yes -o none
info "Grupo ${RG} eliminado."

# Limpieza local: el .env apunta a recursos que ya no existen y la clave de host cambiará.
if [[ -f "${ARCHIVO_ENV}" ]]; then
  rm -f "${ARCHIVO_ENV}"
  info "Eliminado ${ARCHIVO_ENV}"
fi
if [[ -f "${KNOWN_HOSTS}" ]]; then
  rm -f "${KNOWN_HOSTS}"
  info "Eliminado ${KNOWN_HOSTS}"
fi

cat <<'FIN'

Pendiente manual:
  - Quitar la Redirect URI https://<dominio> de la App Registration del frontend
    (green-areas-management-frontend, tenant de Entra External ID) si ya no se usa.
  - Azure puede haber creado el grupo NetworkWatcherRG (sin costo); se puede dejar.
FIN
