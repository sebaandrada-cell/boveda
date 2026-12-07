#!/usr/bin/env bash
# deploy-oracle.sh — Despliega el backend de BÃ³veda en una VM Ubuntu de Oracle Cloud
# (Always Free). Instala Docker, abre puertos 80/443 en el firewall local y levanta
# backend + Caddy (HTTPS automatico) con docker compose.
#
# CORRER EN LA VM (no en tu Mac), desde la carpeta backend/deploy:
#   cd ~/App-Parejas/backend/deploy
#   chmod +x deploy-oracle.sh
#   ./deploy-oracle.sh
#
# REQUISITO PREVIO: en esta carpeta (backend/deploy) tiene que existir un archivo .env
# con las MISMAS claves que ya usa tu backend (si no, los datos cifrados existentes
# se vuelven irrecuperables). Copialo desde tu Mac. Debe contener al menos:
#   MASTER_KEY=<64 hex>
#   JWT_SECRET=<64 hex>
# (opcional: SMTP_HOST/PORT/USER/PASS/FROM si querés enviar el codigo por email).

set -euo pipefail
cd "$(dirname "$0")"

echo "==> 1/5  Verificando archivo .env con las claves..."
if [ ! -f .env ] || ! grep -q '^MASTER_KEY=..*' .env || ! grep -q '^JWT_SECRET=..*' .env; then
  echo "✗ Falta backend/deploy/.env con MASTER_KEY y JWT_SECRET."
  echo "  Copialo desde tu Mac (mismas claves que el backend actual) y volvé a correr."
  exit 1
fi
echo "   OK (.env encontrado)."

echo "==> 2/5  Instalando Docker (si falta)..."
if ! command -v docker >/dev/null 2>&1; then
  sudo apt-get update -y
  sudo apt-get install -y ca-certificates curl
  sudo install -m 0755 -d /etc/apt/keyrings
  sudo curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
  sudo chmod a+r /etc/apt/keyrings/docker.asc
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu $(. /etc/os-release && echo $VERSION_CODENAME) stable" \
    | sudo tee /etc/apt/sources.list.d/docker.list >/dev/null
  sudo apt-get update -y
  sudo apt-get install -y docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
  sudo usermod -aG docker "$USER" || true
fi
echo "   OK (docker $(sudo docker --version | awk '{print $3}' | tr -d ,))."

echo "==> 3/5  Abriendo puertos 80 y 443 en el firewall local (iptables)..."
# Las imagenes Ubuntu de Oracle traen iptables bloqueando todo menos 22.
sudo iptables -C INPUT -p tcp --dport 80 -j ACCEPT 2>/dev/null || sudo iptables -I INPUT 6 -p tcp --dport 80 -j ACCEPT
sudo iptables -C INPUT -p tcp --dport 443 -j ACCEPT 2>/dev/null || sudo iptables -I INPUT 6 -p tcp --dport 443 -j ACCEPT
# Persistir las reglas.
sudo apt-get install -y iptables-persistent >/dev/null 2>&1 || true
sudo netfilter-persistent save >/dev/null 2>&1 || sudo bash -c 'iptables-save > /etc/iptables/rules.v4' 2>/dev/null || true
echo "   OK (80/443 abiertos localmente). Falta abrirlos tambien en la Security List de OCI (ver runbook)."

echo "==> 4/5  Levantando backend + Caddy (docker compose)..."
sudo docker compose up -d --build

echo "==> 5/5  Esperando y verificando /health ..."
sleep 8
if curl -fsS http://localhost:3000/health >/dev/null 2>&1 || sudo docker compose exec -T backend node -e "require('http').get('http://localhost:3000/health',r=>process.exit(r.statusCode===200?0:1)).on('error',()=>process.exit(1))"; then
  echo "   OK: backend respondiendo."
else
  echo "   ⚠ No pude confirmar /health todavia. Revisá: sudo docker compose logs -f"
fi

echo ""
echo "Listo. Cuando DuckDNS apunte a la IP de esta VM y OCI tenga 80/443 abiertos,"
echo "probá:  https://parejas.duckdns.org/privacidad   y   https://parejas.duckdns.org/health"
echo "(Caddy tarda ~30-60s la primera vez en emitir el certificado TLS.)"
