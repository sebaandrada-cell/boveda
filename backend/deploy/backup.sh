#!/usr/bin/env bash
# Copia de seguridad diaria de los datos de Bóveda (base de datos + fotos cifradas).
# Se ejecuta EN LA VM, desde cron. Guarda un .tar.gz en BACKUP_DIR y borra los de más de KEEP_DAYS días.
# Las fotos ya están cifradas de extremo a extremo: la copia no permite verlas.
#
# Instalación (una vez, dentro de la VM):
#   chmod +x ~/App-Parejas-backend/deploy/backup.sh
#   (crontab -l 2>/dev/null; echo "30 3 * * * $HOME/App-Parejas-backend/deploy/backup.sh >> $HOME/backups/backup.log 2>&1") | crontab -
set -euo pipefail

COMPOSE_DIR="${COMPOSE_DIR:-$(cd "$(dirname "$0")" && pwd)}"
VOLUME="${VOLUME:-deploy_parejas_data}"
BACKUP_DIR="${BACKUP_DIR:-$HOME/backups}"
KEEP_DAYS="${KEEP_DAYS:-14}"
STAMP="$(date +%F-%H%M)"
OUT="$BACKUP_DIR/parejas-$STAMP.tar.gz"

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
sudo docker run --rm -v "$VOLUME":/data:ro -v "$BACKUP_DIR":/b alpine \
  tar czf "/b/$(basename "$OUT")" -C /data --exclude='./app.db' --exclude='./app.db-wal' --exclude='./app.db-shm' .
sudo docker compose exec -T backend rm -f /data/snapshot.db

# 3) Comprobar que no está vacía y borrar las antiguas.
test -s "$OUT"
find "$BACKUP_DIR" -name 'parejas-*.tar.gz' -mtime +"$KEEP_DAYS" -delete
echo "$(date -Is) copia OK: $OUT ($(du -h "$OUT" | cut -f1))"
