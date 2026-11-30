#!/bin/bash
# Arranque de un nodo del clúster RabbitMQ (rabbit1 / rabbit2). Lo ejecutan ambos nodos como entrypoint.
#
#   1. Arranca el servidor con el entrypoint oficial de la imagen (cookie, usuario por defecto, etc.).
#   2. Si CLUSTER_JOIN_TO está definido (rabbit2), espera a ese nodo y se une a él:
#        rabbitmqctl stop_app  →  join_cluster rabbit@<nodo>  →  start_app
#      Si ya era miembro (el contenedor se reinició con su volumen), no repite el join.
#   3. Importa las políticas (definitions.json). Es idempotente: se hace en AMBOS nodos y en cada arranque.
#   4. Marca el nodo como listo (/tmp/node-ready): el healthcheck de Docker lo exige.
#
# El usuario NO se importa desde definitions.json: lo crea la imagen en el primer arranque a partir de
# RABBITMQ_DEFAULT_USER / RABBITMQ_DEFAULT_PASS (así las credenciales salen del .env, no de un archivo).
# Si hay "load_definitions" en rabbitmq.conf la imagen NO crea ese usuario, por eso las políticas se importan acá.
set -u

LISTO=/tmp/node-ready
DEFINICIONES=/etc/rabbitmq/definitions.json
rm -f "$LISTO"

log() { echo "[cluster:$(hostname)] $*"; }

/usr/local/bin/docker-entrypoint.sh rabbitmq-server &
SERVIDOR=$!

# docker stop envía SIGTERM al PID 1 (este script): se lo reenviamos al servidor para un apagado ordenado.
detener() {
    log "SIGTERM recibido: deteniendo el nodo"
    kill -TERM "$SERVIDOR" 2>/dev/null
    wait "$SERVIDOR"
    exit $?
}
trap detener TERM INT

# Los comandos de abajo se ejecutan como el usuario "rabbitmq" y solo cuando el entrypoint oficial ya
# escribió la cookie. Si rabbitmqctl corriera como root antes de eso, Erlang crearía una cookie propia
# (de root, ilegible para el servidor) y el nodo caería con "eacces" leyendo .erlang.cookie.
rabbitmqctl()          { gosu rabbitmq rabbitmqctl "$@"; }
rabbitmq-diagnostics() { gosu rabbitmq rabbitmq-diagnostics "$@"; }

log "esperando a que arranque el nodo..."
until [ -s /var/lib/rabbitmq/.erlang.cookie ]; do
    kill -0 "$SERVIDOR" 2>/dev/null || { log "el servidor terminó antes de escribir la cookie"; wait "$SERVIDOR"; exit 1; }
    sleep 1
done
until rabbitmqctl --quiet await_startup >/dev/null 2>&1; do
    kill -0 "$SERVIDOR" 2>/dev/null || { log "el servidor terminó antes de arrancar"; wait "$SERVIDOR"; exit 1; }
    sleep 2
done
log "nodo arriba"

if [ -n "${CLUSTER_JOIN_TO:-}" ]; then
    PAR="rabbit@${CLUSTER_JOIN_TO}"
    if rabbitmqctl --quiet cluster_status 2>/dev/null | grep -q "$PAR"; then
        log "ya forma parte del clúster con $PAR"
    else
        log "esperando a $PAR..."
        until rabbitmq-diagnostics --quiet --node "$PAR" check_running >/dev/null 2>&1; do
            kill -0 "$SERVIDOR" 2>/dev/null || exit 1
            sleep 3
        done
        log "uniéndose a $PAR (stop_app / join_cluster / start_app)"
        rabbitmqctl stop_app \
            && rabbitmqctl join_cluster "$PAR" \
            && rabbitmqctl start_app \
            && log "unido al clúster" \
            || log "ERROR: no se pudo unir al clúster (ver mensajes arriba)"
    fi
fi

if [ -f "$DEFINICIONES" ]; then
    if rabbitmqctl --quiet import_definitions "$DEFINICIONES" >/dev/null 2>&1; then
        log "políticas importadas desde $DEFINICIONES"
    else
        log "AVISO: no se pudieron importar las políticas (¿falta el otro nodo? se reintenta en el próximo arranque)"
    fi
fi

touch "$LISTO"
log "listo"
wait "$SERVIDOR"
