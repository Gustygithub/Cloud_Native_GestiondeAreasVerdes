#!/usr/bin/env bash
# Reposiciona los offsets de un consumer group sobre un tópico (re-procesamiento).
#
# Uso:
#   reset-offsets.sh <grupo> <topico> <earliest|latest|offset N> [--execute]
# Ejemplos:
#   docker exec areasverdes-kafka-1 bash /scripts/reset-offsets.sh metricas-tiempo-real areasverdes.reportes.eventos earliest
#   docker exec areasverdes-kafka-1 bash /scripts/reset-offsets.sh metricas-tiempo-real areasverdes.reportes.eventos offset 42 --execute
#
# Por defecto ejecuta --dry-run (solo muestra el plan). Con --execute aplica el cambio.
# El grupo debe estar INACTIVO (sin consumidores conectados); detener antes el microservicio.
set -euo pipefail
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_comun.sh
source "${DIR}/_comun.sh"

uso() {
  echo "Uso: $0 <grupo> <topico> <earliest|latest|offset N> [--execute]" >&2
  exit 1
}

[ "$#" -ge 3 ] || uso
GRUPO="$1"; TOPICO="$2"; MODO="$3"; shift 3

case "$MODO" in
  earliest) estrategia=(--to-earliest) ;;
  latest)   estrategia=(--to-latest) ;;
  offset)
    [ "$#" -ge 1 ] || uso
    N="$1"; shift
    [[ "$N" =~ ^[0-9]+$ ]] || { echo "El offset debe ser un entero no negativo: $N" >&2; exit 1; }
    estrategia=(--to-offset "$N") ;;
  *) uso ;;
esac

accion=(--dry-run)
if [ "${1:-}" = "--execute" ]; then
  accion=(--execute)
elif [ -n "${1:-}" ]; then
  uso
fi

log "Grupo=${GRUPO} tópico=${TOPICO} estrategia=${estrategia[*]} acción=${accion[*]}"
kbin kafka-consumer-groups --bootstrap-server "$BOOTSTRAP" \
  --group "$GRUPO" --topic "$TOPICO" --reset-offsets "${estrategia[@]}" "${accion[@]}"

if [ "${accion[0]}" = "--dry-run" ]; then
  log "Simulación (dry-run). Agregue --execute para aplicar."
fi
