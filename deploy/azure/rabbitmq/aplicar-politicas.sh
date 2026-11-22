#!/bin/sh
# Aplica las políticas de retención de RabbitMQ en la nube (one-shot 'rabbitmq-init').
#
# Por qué no se usa load_definitions como en local (rabbitmq/definitions.json):
#   cuando RabbitMQ importa definiciones al arrancar, NO crea el usuario por defecto
#   (RABBITMQ_DEFAULT_USER/PASS); habría que versionar el hash de la clave en el JSON.
#   En la nube el usuario lo crea la imagen desde variables de entorno (.env generado en el
#   despliegue) y las políticas se aplican acá, por la HTTP API de gestión, de forma idempotente
#   (PUT reemplaza la política si ya existe).
#
# Las políticas son las MISMAS de rabbitmq/definitions.json (raíz del repo); si cambian allá,
# actualizar también este script.
#
# Variables: RABBITMQ_MGMT_URL (http://rabbitmq:15672), RABBITMQ_USER, RABBITMQ_PASSWORD.
set -eu

URL="${RABBITMQ_MGMT_URL:-http://rabbitmq:15672}"
VHOST="%2F"   # vhost "/" codificado para la URL

: "${RABBITMQ_USER:?falta RABBITMQ_USER}"
: "${RABBITMQ_PASSWORD:?falta RABBITMQ_PASSWORD}"

aplicar() {
  nombre="$1"; cuerpo="$2"
  echo "[rabbitmq-init] aplicando política ${nombre}"
  curl --silent --show-error --fail --max-time 10 \
    -u "${RABBITMQ_USER}:${RABBITMQ_PASSWORD}" \
    -H 'content-type: application/json' \
    -X PUT "${URL}/api/policies/${VHOST}/${nombre}" \
    -d "${cuerpo}"
}

# DLQ de mantenimientos: 7 días y máximo 1000 mensajes.
aplicar retencion-dlq '{
  "pattern": "^areas\\.mantenimiento\\.dlq$",
  "apply-to": "queues",
  "priority": 0,
  "definition": { "message-ttl": 604800000, "max-length": 1000 }
}'

# Colas de trabajo: 1 día y máximo 10000 mensajes.
aplicar retencion-trabajo '{
  "pattern": "^(reportes\\.mantenimiento|notificaciones\\.completado|areas\\.reportes|cuadrilla\\.poda|auditoria\\.reportes)\\.queue$",
  "apply-to": "queues",
  "priority": 0,
  "definition": { "message-ttl": 86400000, "max-length": 10000 }
}'

echo "[rabbitmq-init] políticas aplicadas:"
curl --silent --show-error --fail --max-time 10 \
  -u "${RABBITMQ_USER}:${RABBITMQ_PASSWORD}" "${URL}/api/policies/${VHOST}"
echo
