#!/usr/bin/env bash
# Modifica una configuración dinámica de un tópico (kafka-configs --alter).
#
# Uso:
#   cambiar-config.sh <topico> <clave=valor>[,<clave=valor>...]
# Ejemplos:
#   docker exec areasverdes-kafka-1 bash /scripts/cambiar-config.sh areasverdes.reportes.eventos retention.ms=259200000
#   docker exec areasverdes-kafka-1 bash /scripts/cambiar-config.sh areasverdes.metricas.area min.cleanable.dirty.ratio=0.05
#
# Muestra la configuración antes y después del cambio.
set -euo pipefail
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_comun.sh
source "${DIR}/_comun.sh"

if [ "$#" -ne 2 ] || [[ "$2" != *=* ]]; then
  echo "Uso: $0 <topico> <clave=valor>[,<clave=valor>...]" >&2
  exit 1
fi
TOPICO="$1"; CONFIG="$2"

log "Configuración actual de ${TOPICO}:"
kbin kafka-configs --bootstrap-server "$BOOTSTRAP" --entity-type topics --entity-name "$TOPICO" --describe

log "Aplicando ${CONFIG} ..."
kbin kafka-configs --bootstrap-server "$BOOTSTRAP" --entity-type topics --entity-name "$TOPICO" \
  --alter --add-config "$CONFIG"

log "Configuración resultante de ${TOPICO}:"
kbin kafka-configs --bootstrap-server "$BOOTSTRAP" --entity-type topics --entity-name "$TOPICO" --describe
