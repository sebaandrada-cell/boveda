#!/usr/bin/env bash
# Comando forzado para la clave SSH que solo sirve para llevarse copias fuera de la VM.
# En ~/.ssh/authorized_keys de la VM, en una sola línea:
#   restrict,command="/home/ubuntu/App-Parejas-backend/deploy/copia-servir.sh" ssh-ed25519 AAAA... copias
# Con esa clave solo se puede pedir: «ultima», «sha <nombre>» o «cat <nombre>».
# No da shell, ni sudo, ni reenvío de puertos.
set -euo pipefail
DIR="${BACKUP_DIR:-$HOME/backups}"
PAT='^parejas-[0-9]{4}-[0-9]{2}-[0-9]{2}-[0-9]{4}\.tar\.gz(\.age)?$'

read -r cmd arg extra <<< "${SSH_ORIGINAL_COMMAND:-}" || true
if [ -n "${extra:-}" ]; then echo "orden no permitida" >&2; exit 2; fi

case "${cmd:-}" in
  ultima)
    ls -1 "$DIR" | grep -E "$PAT" | sed -E 's/\.age$//' | sort -u | tail -1 | while read -r base; do
      if [ -f "$DIR/$base.age" ]; then echo "$base.age"; else echo "$base"; fi
    done
    ;;
  sha|cat)
    if [[ ! "${arg:-}" =~ $PAT ]] || [ ! -f "$DIR/$arg" ]; then echo "nombre no válido" >&2; exit 2; fi
    if [ "$cmd" = sha ]; then sha256sum "$DIR/$arg" | cut -d' ' -f1; else cat "$DIR/$arg"; fi
    ;;
  *)
    echo "orden no permitida" >&2; exit 2
    ;;
esac
