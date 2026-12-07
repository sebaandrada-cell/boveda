#!/usr/bin/env bash
# start.sh — Arranque del backend de BÃ³veda.
# - Genera las claves UNA sola vez en .env (estables entre reinicios) y las reutiliza.
# - Instala dependencias si faltan.
# - Levanta el servidor con el flag de node:sqlite.
#
# Uso:   ./start.sh            (puerto 3000 por defecto)
#        PORT=4000 ./start.sh

set -euo pipefail
cd "$(dirname "$0")"

# 1) Requiere Node >= 22.5 (modulo nativo node:sqlite).
NODE_MAJOR=$(node -p "process.versions.node.split('.')[0]" 2>/dev/null || echo 0)
NODE_MINOR=$(node -p "process.versions.node.split('.')[1]" 2>/dev/null || echo 0)
if [ "$NODE_MAJOR" -lt 22 ] || { [ "$NODE_MAJOR" -eq 22 ] && [ "$NODE_MINOR" -lt 5 ]; }; then
  echo "✗ Necesitás Node >= 22.5 (tenés $(node -v 2>/dev/null || echo 'ninguno'))."; exit 1
fi

gen_key() { node -e "console.log(require('crypto').randomBytes(32).toString('hex'))"; }

# 2) Crear .env la primera vez con claves generadas. Se regenera si falta o no tiene JWT_SECRET;
#    si ya tiene claves validas, NO se tocan (deben ser estables entre reinicios).
if [ ! -s .env ] || ! grep -q '^JWT_SECRET=..*' .env; then
  echo "→ Generando claves en .env (guardalas/respaldalas: si se pierden, los datos son irrecuperables)."
  cat > .env <<EOF
PORT=3000
MASTER_KEY=$(gen_key)
JWT_SECRET=$(gen_key)
KMS_PROVIDER=local
EOF
  echo "  .env creado."
else
  echo "→ Reutilizando claves existentes de .env."
fi

# 3) El .env lo carga Node con --env-file (robusto: admite valores con espacios,
#    como un App Password o SMTP_FROM, y NO ejecuta nada del archivo).
#    Si se pasa PORT por linea de comandos, tiene prioridad sobre el .env.
if [ -n "${PORT:-}" ]; then export PORT; fi

# 3b) Base de datos y blobs FUERA de iCloud. La carpeta del proyecto está en ~/Documents,
#     que iCloud sincroniza; eso bloquea/corrompe los archivos de SQLite (app.db-wal/-shm)
#     y hace que el servidor se cuelgue al abrir la base. Por eso los guardamos en
#     ~/Library/Application Support/AppParejas (no sincronizado). Se puede sobreescribir
#     exportando DB_PATH / BLOB_DIR antes de correr este script.
: "${DB_PATH:=$HOME/Library/Application Support/AppParejas/app.db}"
: "${BLOB_DIR:=$HOME/Library/Application Support/AppParejas/blobs}"
export DB_PATH BLOB_DIR
mkdir -p "$(dirname "$DB_PATH")" "$BLOB_DIR"

# 3c) Limpieza previa: matar backends anteriores, liberar el puerto y borrar locks WAL
#     huérfanos. Esto evita el cuelgue clásico "se queda en Arrancando…" cuando un
#     proceso viejo seguía vivo reteniendo el puerto o el lock de la base.
#     Puerto efectivo: PORT del entorno > PORT del .env > 3000.
PORT_EFF="${PORT:-$(grep -E '^PORT=' .env 2>/dev/null | head -1 | cut -d= -f2)}"
PORT_EFF="${PORT_EFF:-3000}"

# a) Matar cualquier instancia anterior del server (patrón amplio: cubre cualquier flag).
pkill -f "src/server.js" 2>/dev/null || true

# b) Liberar el puerto por si quedó algo escuchando (zombi de otra terminal/IDE).
if command -v lsof >/dev/null 2>&1; then
  PORT_PIDS=$(lsof -ti "tcp:$PORT_EFF" 2>/dev/null || true)
  if [ -n "$PORT_PIDS" ]; then
    echo "→ Liberando el puerto $PORT_EFF (matando: $PORT_PIDS)."
    echo "$PORT_PIDS" | xargs kill -9 2>/dev/null || true
  fi
fi

# Darle un instante al SO para soltar el puerto y los file locks.
sleep 0.4

# c) Borrar locks WAL huérfanos SOLO si nadie está usando la base (si lsof no reporta
#    ningún proceso sobre app.db). Un -wal/-shm trabado de un crash anterior puede
#    colgar la apertura de SQLite. Es seguro: ya matamos todo arriba.
if [ -f "$DB_PATH-wal" ] || [ -f "$DB_PATH-shm" ]; then
  DB_INUSE=""
  if command -v lsof >/dev/null 2>&1; then
    DB_INUSE=$(lsof -t "$DB_PATH" 2>/dev/null || true)
  fi
  if [ -z "$DB_INUSE" ]; then
    echo "→ Limpiando locks WAL huérfanos (app.db-wal / app.db-shm)."
    rm -f "$DB_PATH-wal" "$DB_PATH-shm"
  fi
fi

# 3d) Pre-flight iCloud (macOS): si el proyecto vive en una carpeta sincronizada por
#     iCloud (~/Documents, ~/Desktop, iCloud Drive), sus archivos pueden quedar
#     "evictados" (solo en la nube; aparecen como placeholders .icloud). Al hacer
#     import, Node intenta leerlos, iCloud los baja on-demand y el arranque se
#     CUELGA → es el síntoma de "se queda en Arrancando…". Forzamos la descarga de
#     todos los archivos del backend (incluido node_modules) antes de lanzar Node.
if find . -name '*.icloud' -print -quit 2>/dev/null | grep -q .; then
  PEND=$(find . -name '*.icloud' 2>/dev/null | wc -l | tr -d ' ')
  echo "→ iCloud: hay $PEND archivo(s) sin descargar. Bajándolos (evita el cuelgue al arrancar)…"
  command -v brctl >/dev/null 2>&1 && brctl download "$PWD" 2>/dev/null || true
  # Garantía: leer cada archivo dispara su descarga on-demand. En paralelo para que sea rápido.
  find . -type f -print0 2>/dev/null | xargs -0 -P 8 -I{} sh -c 'cat "{}" >/dev/null 2>&1 || true'
  # Esperar hasta ~120s a que no queden placeholders.
  for _ in $(seq 1 120); do
    [ "$(find . -name '*.icloud' 2>/dev/null | wc -l | tr -d ' ')" = "0" ] && break
    sleep 1
  done
  echo "  iCloud: archivos del backend descargados."
fi

# 4) Instalar dependencias si faltan.
if [ ! -d node_modules ]; then
  echo "→ Instalando dependencias…"; npm install --silent
fi

# 5) Levantar. El server corre en PRIMER PLANO: esta terminal queda "ocupada" a
#    propósito mientras el backend vive. Cuando logra escuchar imprime su banner
#    ("BÃ³veda backend escuchando en…"). Para pararlo: Ctrl+C.
#
#    Watchdog: si en BOOT_TIMEOUT segundos NO apareció el banner, casi seguro la
#    apertura de SQLite se colgó (típicamente porque iCloud está bajando los
#    archivos del proyecto on-demand, o por un lock trabado). Avisamos para que no
#    te quedes esperando sin saber qué pasa. No matamos el proceso: si solo tarda
#    en bajar de iCloud, terminará de arrancar igual.
BOOT_TIMEOUT="${BOOT_TIMEOUT:-15}"
LOG="$(mktemp -t appparejas.XXXXXX)"
trap 'rm -f "$LOG"' EXIT

(
  for _ in $(seq 1 "$BOOT_TIMEOUT"); do
    sleep 1
    grep -q "escuchando en" "$LOG" 2>/dev/null && exit 0
  done
  if ! grep -q "escuchando en" "$LOG" 2>/dev/null; then
    echo "" >&2
    echo "⚠️  Pasaron ${BOOT_TIMEOUT}s y el backend todavía no escucha." >&2
    echo "    Lo más probable: se está colgando al ABRIR la base (src/db.js)." >&2
    echo "    Causas frecuentes:" >&2
    echo "      • iCloud está bajando los archivos del proyecto on-demand (carpeta en ~/Documents)." >&2
    echo "        → Mové el repo a una carpeta NO sincronizada (ej. ~/dev/) y reintentá." >&2
    echo "      • Lock WAL trabado o proceso viejo. Probá: pkill -f src/server.js" >&2
    echo "    (Si solo era iCloud bajando, puede que termine de arrancar en breve.)" >&2
  fi
) &
WATCHDOG_PID=$!
# Cuando el server termine (Ctrl+C), limpiar el watchdog.
trap 'kill "$WATCHDOG_PID" 2>/dev/null; rm -f "$LOG"' EXIT

echo "→ Arrancando BÃ³veda backend…  (Ctrl+C para parar)"
node --env-file=.env --experimental-sqlite src/server.js 2>&1 | tee "$LOG"
