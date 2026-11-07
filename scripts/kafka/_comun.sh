#!/usr/bin/env bash
# Utilidades compartidas por los scripts de Kafka (se carga con 'source').
# Variables sobreescribibles:
#   BOOTSTRAP  servidores bootstrap (por defecto red docker interna).
#   KAFKA_BIN  prefijo de los binarios; vacío en cp-kafka (kafka-topics),
#              o p.ej. '/opt/kafka/bin/' con sufijo '.sh' vía KAFKA_SUFIJO.
set -euo pipefail

BOOTSTRAP="${BOOTSTRAP:-kafka-1:29092,kafka-2:29092,kafka-3:29092}"
KAFKA_BIN="${KAFKA_BIN:-}"
KAFKA_SUFIJO="${KAFKA_SUFIJO:-}"

kbin() {
  # Resuelve el nombre del binario (kafka-topics, kafka-configs, ...).
  local nombre="$1"; shift
  "${KAFKA_BIN}${nombre}${KAFKA_SUFIJO}" "$@"
}

log() { printf '[%s] %s\n' "$(date '+%H:%M:%S')" "$*"; }
