#!/usr/bin/env bash
# =============================================================================
# Apaga (o enciende) el despliegue de Áreas Verdes en Azure para no gastar crédito.
#
#   ./deploy/azure/apagar.sh              # desasigna las VMs y detiene PostgreSQL
#   ./deploy/azure/apagar.sh --encender   # las vuelve a encender (los contenedores
#                                         # arrancan solos: restart unless-stopped)
#   ./deploy/azure/apagar.sh --estado     # solo muestra el estado
#
# "deallocate" libera el cómputo: la VM deja de cobrarse (siguen el disco y la IP
# estática, unos pocos USD al mes). PostgreSQL detenido no cobra cómputo, pero Azure lo
# vuelve a encender solo a los 7 días: hay que apagarlo de nuevo si sigue sin usarse.
# Para redesplegar código nuevo basta con ./deploy/azure/desplegar.sh (también enciende).
# =============================================================================
set -euo pipefail

SUSCRIPCION="${SUSCRIPCION:-}"
RG="${RG:-rg-areasverdes}"
MODO="${1:---apagar}"

info()  { printf '    %s\n' "$*"; }
error() { printf '\033[1;31m[ERROR]\033[0m %s\n' "$*" >&2; exit 1; }

command -v az >/dev/null 2>&1 || error "Falta Azure CLI (az)."
az account show -o none 2>/dev/null || error "No hay sesión de Azure CLI. Ejecutá 'az login'."
[[ -n "${SUSCRIPCION}" ]] && az account set --subscription "${SUSCRIPCION}"
[[ "$(az group exists --name "${RG}")" == "true" ]] || error "El grupo de recursos ${RG} no existe."

VMS="$(az vm list -g "${RG}" --query "[].name" -o tsv)"
PGS="$(az postgres flexible-server list -g "${RG}" --query "[].name" -o tsv 2>/dev/null || true)"

mostrar_estado() {
  local vm pg
  echo "Estado en ${RG}:"
  for vm in ${VMS}; do
    info "VM ${vm}: $(az vm get-instance-view -g "${RG}" -n "${vm}" \
      --query "instanceView.statuses[?starts_with(code,'PowerState/')].displayStatus | [0]" -o tsv)"
  done
  for pg in ${PGS}; do
    info "PostgreSQL ${pg}: $(az postgres flexible-server show -g "${RG}" -n "${pg}" --query state -o tsv)"
  done
}

case "${MODO}" in
  --apagar)
    for vm in ${VMS}; do
      info "Desasignando VM ${vm} (deja de cobrar cómputo)..."
      az vm deallocate -g "${RG}" -n "${vm}" -o none
    done
    for pg in ${PGS}; do
      estado="$(az postgres flexible-server show -g "${RG}" -n "${pg}" --query state -o tsv)"
      if [[ "${estado}" == "Ready" ]]; then
        info "Deteniendo PostgreSQL ${pg}..."
        az postgres flexible-server stop -g "${RG}" -n "${pg}" -o none
      else
        info "PostgreSQL ${pg}: ${estado} (no se toca)"
      fi
    done
    mostrar_estado
    echo "Listo. Recordá: Azure reenciende PostgreSQL solo a los 7 días detenido."
    ;;
  --encender)
    for pg in ${PGS}; do
      estado="$(az postgres flexible-server show -g "${RG}" -n "${pg}" --query state -o tsv)"
      if [[ "${estado}" == "Stopped" ]]; then
        info "Encendiendo PostgreSQL ${pg}..."
        az postgres flexible-server start -g "${RG}" -n "${pg}" -o none
      fi
    done
    for vm in ${VMS}; do
      info "Encendiendo VM ${vm}..."
      az vm start -g "${RG}" -n "${vm}" -o none
    done
    mostrar_estado
    echo "Listo. Los contenedores tardan unos minutos en quedar sanos (Kafka primero)."
    echo "Si cambió tu IP pública, el SSH queda bloqueado: ejecutá desplegar.sh para actualizar la regla."
    ;;
  --estado)
    mostrar_estado
    ;;
  *)
    error "Uso: $0 [--apagar|--encender|--estado]"
    ;;
esac
