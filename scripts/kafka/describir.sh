#!/usr/bin/env bash
# Describe el estado del clúster Kafka de Áreas Verdes:
#   - tópicos areasverdes.*: particiones, líder, réplicas, ISR y configs no default,
#   - particiones sub-replicadas (ISR < RF),
#   - consumer groups, con su asignación y LAG por partición.
#
# Uso:
#   docker exec areasverdes-kafka-1 bash /scripts/describir.sh            # todos
#   docker exec areasverdes-kafka-1 bash /scripts/describir.sh areasverdes.reportes.eventos
#   Desde el host con binarios de Kafka instalados:
#   BOOTSTRAP=localhost:9092 KAFKA_BIN=/opt/kafka/bin/ KAFKA_SUFIJO=.sh ./describir.sh
set -euo pipefail
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_comun.sh
source "${DIR}/_comun.sh"

TOPICO="${1:-}"

echo "================ TÓPICOS ================"
if [ -n "$TOPICO" ]; then
  kbin kafka-topics --bootstrap-server "$BOOTSTRAP" --describe --topic "$TOPICO"
  topicos="$TOPICO"
else
  topicos="$(kbin kafka-topics --bootstrap-server "$BOOTSTRAP" --list | grep '^areasverdes\.' || true)"
  for t in $topicos; do
    kbin kafka-topics --bootstrap-server "$BOOTSTRAP" --describe --topic "$t"
    echo
  done
fi

echo "================ CONFIGURACIÓN (overrides) ================"
for t in $topicos; do
  kbin kafka-configs --bootstrap-server "$BOOTSTRAP" --entity-type topics --entity-name "$t" --describe
done

echo "================ PARTICIONES SUB-REPLICADAS ================"
kbin kafka-topics --bootstrap-server "$BOOTSTRAP" --describe --under-replicated-partitions || true

echo "================ CONSUMER GROUPS ================"
kbin kafka-consumer-groups --bootstrap-server "$BOOTSTRAP" --list || true

echo "================ LAG POR GRUPO ================"
kbin kafka-consumer-groups --bootstrap-server "$BOOTSTRAP" --describe --all-groups || true

echo "================ MIEMBROS POR GRUPO ================"
kbin kafka-consumer-groups --bootstrap-server "$BOOTSTRAP" --describe --all-groups --members || true
