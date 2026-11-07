#!/usr/bin/env bash
# Crea (de forma idempotente) todos los tópicos del contrato Kafka de Áreas Verdes.
#
# Uso:
#   - Automático: servicio 'kafka-init' de docker-compose-kafka.yml.
#   - Manual:     docker exec areasverdes-kafka-1 bash /scripts/crear-topicos.sh
#   - Un solo broker / pruebas: REPLICAS=1 MIN_ISR=1 BOOTSTRAP=localhost:9092 ./crear-topicos.sh
#
# Variables:
#   BOOTSTRAP  (default kafka-1:29092,kafka-2:29092,kafka-3:29092)
#   REPLICAS   factor de replicación (default 3) -> app.kafka.topicos.replicas
#   MIN_ISR    min.insync.replicas    (default 2) -> app.kafka.topicos.min-isr
#   ESTRICTO   1 (default) => exit 2 si particiones/RF difieren del contrato; 0 => solo WARN
#
# Idempotente y con detección de deriva respecto al contrato:
#   1. --if-not-exists: re-ejecutarlo no falla si el tópico ya existe.
#   2. Las configs dinámicas del contrato (retention.ms, cleanup.policy,
#      min.insync.replicas, ...) se RE-APLICAN siempre con kafka-configs --alter,
#      así un tópico creado antes con otros valores queda corregido.
#   3. Particiones y factor de replicación NO se pueden corregir de forma segura
#      (las particiones solo crecen y cambian el mapeo key->partición; el RF exige
#      una reasignación). Si difieren del contrato se registra un ERROR y el script
#      termina con código 2, para que 'docker compose ps -a kafka-init' muestre la deriva.
#      Con ESTRICTO=0 solo se advierte (exit 0).
set -euo pipefail
DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=_comun.sh
source "${DIR}/_comun.sh"

REPLICAS="${REPLICAS:-3}"
MIN_ISR="${MIN_ISR:-2}"
ESTRICTO="${ESTRICTO:-1}"
DERIVAS=0

# Comprueba que particiones y RF del tópico coincidan con el contrato.
verificar() {
  local topico="$1" particiones="$2" desc actual_part actual_rf
  desc="$(kbin kafka-topics --bootstrap-server "$BOOTSTRAP" --describe --topic "$topico" | grep -m1 'PartitionCount')"
  actual_part="$(printf '%s' "$desc" | sed -n 's/.*PartitionCount:[[:space:]]*\([0-9]*\).*/\1/p')"
  actual_rf="$(printf '%s' "$desc" | sed -n 's/.*ReplicationFactor:[[:space:]]*\([0-9]*\).*/\1/p')"
  if [ "$actual_part" != "$particiones" ]; then
    log "ERROR: ${topico} tiene ${actual_part:-?} particiones y el contrato exige ${particiones}" \
        "(crear de nuevo el tópico o, si es menor, 'kafka-topics --alter --partitions')."
    DERIVAS=$((DERIVAS + 1))
  fi
  if [ "$actual_rf" != "$REPLICAS" ]; then
    log "ERROR: ${topico} tiene RF=${actual_rf:-?} y se esperaba RF=${REPLICAS}" \
        "(requiere kafka-reassign-partitions)."
    DERIVAS=$((DERIVAS + 1))
  fi
  if [ "$actual_part" = "$particiones" ] && [ "$actual_rf" = "$REPLICAS" ]; then
    log "OK: ${topico} particiones=${actual_part} RF=${actual_rf}"
  fi
}

crear() {
  local topico="$1" particiones="$2"; shift 2
  local args=() cfg configs
  for cfg in "$@"; do args+=(--config "$cfg"); done
  configs="$(IFS=,; printf '%s' "$*")"
  log "Creando tópico ${topico} (particiones=${particiones}, RF=${REPLICAS}) ..."
  kbin kafka-topics --bootstrap-server "$BOOTSTRAP" --create --if-not-exists \
    --topic "$topico" --partitions "$particiones" --replication-factor "$REPLICAS" \
    "${args[@]}"
  # Re-aplica las configs dinámicas del contrato (corrige deriva si el tópico ya existía).
  kbin kafka-configs --bootstrap-server "$BOOTSTRAP" --entity-type topics --entity-name "$topico" \
    --alter --add-config "$configs" >/dev/null
  verificar "$topico" "$particiones"
}

log "Esperando a que el clúster responda en ${BOOTSTRAP} ..."
for intento in $(seq 1 30); do
  if kbin kafka-topics --bootstrap-server "$BOOTSTRAP" --list >/dev/null 2>&1; then break; fi
  if [ "$intento" -eq 30 ]; then log "ERROR: el clúster no respondió"; exit 1; fi
  sleep 2
done

# 1) Eventos de reportes ciudadanos.
#    6 particiones: es el tópico de mayor volumen; permite hasta 6 consumidores
#    paralelos por grupo (ms-metricas usa concurrency 3 y escala a 2 instancias).
#    key=areaVerdeId => todos los eventos de un área caen en la misma partición (orden por área).
#    delete + 7 días: los eventos se reprocesan desde el inicio dentro de una semana.
#    min.insync.replicas=2 con acks=all: una escritura se confirma solo si está en 2 de 3 brokers.
crear areasverdes.reportes.eventos 6 \
  cleanup.policy=delete \
  retention.ms=604800000 \
  min.insync.replicas="$MIN_ISR"

# 2) Eventos de mantenimientos.
#    3 particiones: menor volumen que los reportes.
#    30 días de retención: sirve como log de auditoría consultable por reportes-auditoria.
crear areasverdes.mantenimientos.eventos 3 \
  cleanup.policy=delete \
  retention.ms=2592000000 \
  min.insync.replicas="$MIN_ISR"

# 3) Snapshot de métricas por área (tabla compactada).
#    cleanup.policy=compact: Kafka conserva solo el último valor por key (areaVerdeId),
#      así un consumidor nuevo reconstruye el estado actual leyendo desde el inicio.
#    min.cleanable.dirty.ratio=0.1: compacta pronto (10% de registros obsoletos basta).
#    segment.ms=1h: cierra segmentos cada hora para que el compactador pueda actuar
#      (el segmento activo nunca se compacta).
#    delete.retention.ms=1 día: los tombstones (value null) se mantienen 24h para que
#      los consumidores alcancen a ver el borrado.
crear areasverdes.metricas.area 3 \
  cleanup.policy=compact \
  min.cleanable.dirty.ratio=0.1 \
  segment.ms=3600000 \
  delete.retention.ms=86400000 \
  min.insync.replicas="$MIN_ISR"

# 4) Dead Letter Topics.
#    Mismas particiones que el tópico origen: DeadLetterPublishingRecoverer publica en
#    la MISMA partición del mensaje fallido, por lo que deben existir.
#    14 días: ventana para inspeccionar y reinyectar mensajes fallidos.
crear areasverdes.reportes.eventos.DLT 6 \
  cleanup.policy=delete \
  retention.ms=1209600000 \
  min.insync.replicas="$MIN_ISR"

crear areasverdes.mantenimientos.eventos.DLT 3 \
  cleanup.policy=delete \
  retention.ms=1209600000 \
  min.insync.replicas="$MIN_ISR"

log "Tópicos presentes en el clúster:"
kbin kafka-topics --bootstrap-server "$BOOTSTRAP" --list | grep '^areasverdes\.' || true
if [ "$DERIVAS" -gt 0 ]; then
  log "Se detectaron ${DERIVAS} diferencias de particiones/RF respecto al contrato."
  if [ "$ESTRICTO" = "1" ]; then exit 2; fi
  log "WARN: ESTRICTO=0, se continúa a pesar de la deriva."
  exit 0
fi
log "Listo: tópicos coherentes con el contrato."
