#!/usr/bin/env bash
# Copia de seguridad diaria de los datos de Bóveda (base de datos + fotos cifradas).
# Se ejecuta EN LA VM, desde cron. Guarda un .tar.gz en BACKUP_DIR y borra los de más de KEEP_DAYS días.
# Las fotos ya están cifradas de extremo a extremo: la copia no permite verlas.
#
# Instalación (una vez, dentro de la VM):
#   chmod +x ~/App-Parejas-backend/deploy/backup.sh
#   (crontab -l 2>/dev/null; echo "30 3 * * * $HOME/App-Parejas-backend/deploy/backup.sh >> $HOME/backups/backup.log 2>&1") | crontab -
#
# Cifrado (obligatorio): AGE_RECIPIENT_FILE debe tener una o más claves públicas age. La copia se escribe
# directamente cifrada como parejas-AAAA-MM-DD-HHMM.tar.gz.age y nunca en claro. Sin ese fichero el script
# termina con error en vez de guardar la base de datos en claro (solo para pruebas: BACKUP_ALLOW_PLAINTEXT=1).
# Para restaurar hace falta la clave privada correspondiente: age -d -i clave.txt copia.tar.gz.age | tar xz
set -euo pipefail
umask 077
export PATH="/usr/local/bin:/usr/bin:/bin:$PATH"   # cron trae un PATH mínimo

COMPOSE_DIR="${COMPOSE_DIR:-$(cd "$(dirname "$0")" && pwd)}"
VOLUME="${VOLUME:-deploy_parejas_data}"
BACKUP_DIR="${BACKUP_DIR:-$HOME/backups}"
KEEP_DAYS="${KEEP_DAYS:-14}"
STAMP="$(date +%F-%H%M)"
AGE_RECIPIENT_FILE="${AGE_RECIPIENT_FILE:-$HOME/.config/boveda/age-recipient}"
OUT="$BACKUP_DIR/parejas-$STAMP.tar.gz"
if [ ! -s "$AGE_RECIPIENT_FILE" ] && [ "${BACKUP_ALLOW_PLAINTEXT:-0}" != "1" ]; then
  echo "$(date -Is) ERROR: falta la clave pública age en $AGE_RECIPIENT_FILE; no se hace copia en claro" >&2
  exit 1
fi
if [ -s "$AGE_RECIPIENT_FILE" ]; then
  command -v age >/dev/null || { echo "$(date -Is) ERROR: falta age >= 1.4 (binario oficial de github.com/FiloSottile/age/releases, verificado por hash)" >&2; exit 1; }
  OUT="$OUT.age"
fi
PARTE="$OUT.parte"
trap 'rm -f "${PARTE:?}"' EXIT

mkdir -p "$BACKUP_DIR"

# 1) Instantánea coherente de SQLite con el servidor en marcha (VACUUM INTO no bloquea a los clientes).
cd "$COMPOSE_DIR"
sudo docker compose exec -T backend node --experimental-sqlite -e '
  const { DatabaseSync } = require("node:sqlite");
  const db = new DatabaseSync(process.env.DB_PATH);
  require("node:fs").rmSync("/data/snapshot.db", { force: true });
  db.exec("VACUUM INTO \x27/data/snapshot.db\x27");
' 2>/dev/null

# 2) Empaquetar la instantánea y las fotos cifradas (sin la base viva ni sus ficheros -wal/-shm).
#    El tar sale por la salida estándar: si hay clave age se cifra antes de tocar el disco.
empaquetar() {
  sudo docker run --rm -v "$VOLUME":/data:ro alpine \
    tar czf - -C /data --exclude='./app.db' --exclude='./app.db-wal' --exclude='./app.db-shm' .
}
if [[ "$OUT" == *.age ]]; then
  empaquetar | age -R "$AGE_RECIPIENT_FILE" > "$PARTE"
else
  empaquetar > "$PARTE"
  tar -tzf "$PARTE" > /dev/null
fi
mv "$PARTE" "$OUT"
trap - EXIT
sudo docker compose exec -T backend rm -f /data/snapshot.db

# 3) Comprobar que no está vacía y borrar las antiguas.
test -s "$OUT"
find "$BACKUP_DIR" \( -name 'parejas-*.tar.gz' -o -name 'parejas-*.tar.gz.age' \) -mtime +"$KEEP_DAYS" -delete
echo "$(date -Is) copia OK: $OUT ($(du -h "$OUT" | cut -f1))"

# 4) Copia fuera de Oracle: si hay credenciales de Backblaze B2 (~/.config/boveda/b2.env), sube la copia cifrada.
if [[ "$OUT" == *.age ]] && [ -s "${B2_ENV_FILE:-$HOME/.config/boveda/b2.env}" ]; then
  "$COMPOSE_DIR/b2-subir.sh" "$OUT" || { echo "$(date -Is) ERROR: no se pudo subir $OUT a B2" >&2; exit 1; }
fi

# 5) Marca de que todo salió bien, incluida la subida. /health dice si es reciente y .github/workflows/vigilancia.yml avisa si no.
sudo docker compose exec -T backend touch /data/backup-ok
