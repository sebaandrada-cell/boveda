#!/usr/bin/env bash
# Sube un archivo (ya cifrado con age) al bucket privado de Backblaze B2, con la API nativa.
# Uso: b2-subir.sh /ruta/parejas-AAAA-MM-DD-HHMM.tar.gz.age
# Credenciales: ~/.config/boveda/b2.env (B2_KEY_ID y B2_APP_KEY), permisos 600. Nunca se imprimen
# ni van en la línea de órdenes: curl las lee por la entrada estándar (-K -).
# La clave es de solo escritura, así que la comprobación es la respuesta de b2_upload_file
# (nombre, tamaño y SHA-1 que B2 calculó), no un listado.
set -euo pipefail
umask 077
export PATH="/usr/local/bin:/usr/bin:/bin:$PATH"

ARCHIVO="${1:?falta el archivo}"
ENV_FILE="${B2_ENV_FILE:-$HOME/.config/boveda/b2.env}"
NOMBRE=$(basename "$ARCHIVO")
[[ "$NOMBRE" =~ ^parejas-[0-9]{4}-[0-9]{2}-[0-9]{2}-[0-9]{4}\.tar\.gz\.age$ ]] || { echo "$(date -Is) B2: solo subo copias .age ($NOMBRE)" >&2; exit 1; }
[ -s "$ENV_FILE" ] || { echo "$(date -Is) B2: falta $ENV_FILE" >&2; exit 1; }

B2_KEY_ID=$(sed -n 's/^B2_KEY_ID=//p' "$ENV_FILE")
B2_APP_KEY=$(sed -n 's/^B2_APP_KEY=//p' "$ENV_FILE")
[ -n "$B2_KEY_ID" ] && [ -n "$B2_APP_KEY" ] || { echo "$(date -Is) B2: b2.env incompleto" >&2; exit 1; }

json() { python3 -c 'import json,sys; d=json.load(sys.stdin)
for k in sys.argv[1].split("."): d=d[k]
print(d)' "$1"; }

# 1) Autorizar (usuario:clave por stdin, no en argv)
AUTH=$(printf 'user = "%s:%s"\n' "$B2_KEY_ID" "$B2_APP_KEY" | curl -sS --fail-with-body --max-time 30 -K - \
  https://api.backblazeb2.com/b2api/v3/b2_authorize_account)
unset B2_APP_KEY
TOKEN=$(echo "$AUTH" | json authorizationToken)
API=$(echo "$AUTH" | json apiInfo.storageApi.apiUrl)
BUCKET_ID=$(echo "$AUTH" | json apiInfo.storageApi.bucketId)

# 2) URL de subida
UP=$(printf 'header = "Authorization: %s"\n' "$TOKEN" | curl -sS --fail-with-body --max-time 30 -K - \
  -H 'Content-Type: application/json' -d "{\"bucketId\":\"$BUCKET_ID\"}" "$API/b2api/v3/b2_get_upload_url")
UP_URL=$(echo "$UP" | json uploadUrl)
UP_TOKEN=$(echo "$UP" | json authorizationToken)

# 3) Subir con SHA-1 (B2 rechaza el archivo si no coincide)
SHA1=$(sha1sum "$ARCHIVO" | cut -d' ' -f1)
TAM=$(stat -c %s "$ARCHIVO")
RES=$(printf 'header = "Authorization: %s"\n' "$UP_TOKEN" | curl -sS --fail-with-body --max-time 300 --retry 2 -K - \
  -H "X-Bz-File-Name: $NOMBRE" -H 'Content-Type: application/octet-stream' \
  -H "X-Bz-Content-Sha1: $SHA1" --data-binary "@$ARCHIVO" "$UP_URL")

# 4) Comprobar la respuesta de B2
R_NOMBRE=$(echo "$RES" | json fileName); R_TAM=$(echo "$RES" | json contentLength); R_SHA1=$(echo "$RES" | json contentSha1)
if [ "$R_NOMBRE" = "$NOMBRE" ] && [ "$R_TAM" = "$TAM" ] && [ "$R_SHA1" = "$SHA1" ]; then
  echo "$(date -Is) B2 OK: $NOMBRE ($TAM bytes, sha1 igual)"
else
  echo "$(date -Is) B2 ERROR: la respuesta no coincide con el archivo" >&2; exit 1
fi
