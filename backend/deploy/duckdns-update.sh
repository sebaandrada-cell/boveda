#!/usr/bin/env bash
# duckdns-update.sh — Actualiza la IP pública de tu dominio DuckDNS.
# Lee DUCKDNS_DOMAIN y DUCKDNS_TOKEN de duckdns.env (archivo local, no versionado).
# Uso manual:   ./duckdns-update.sh
# Automático (IP dinámica): agregar a cron cada 5 min (ver más abajo).

set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./duckdns.env; set +a

if [ "$DUCKDNS_DOMAIN" = "COMPLETAR_SUBDOMINIO" ]; then
  echo "✗ Falta completar DUCKDNS_DOMAIN en duckdns.env (la parte antes de .duckdns.org)."; exit 1
fi

resp=$(curl -s "https://www.duckdns.org/update?domains=${DUCKDNS_DOMAIN}&token=${DUCKDNS_TOKEN}&ip=")
echo "DuckDNS (${DUCKDNS_DOMAIN}.duckdns.org): ${resp}"
[ "$resp" = "OK" ] || { echo "✗ DuckDNS respondió '${resp}' (revisá dominio/token)."; exit 1; }

# --- Para correrlo solo cada 5 minutos, agregá esta línea a tu crontab (crontab -e):
#   */5 * * * * "/Users/sebas/Documents/Claude/Projects/App Parejas/backend/deploy/duckdns-update.sh" >> /tmp/duckdns.log 2>&1
