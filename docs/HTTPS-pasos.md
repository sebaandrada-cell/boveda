# HTTPS — pasos exactos (Cloudflare Tunnel vs DuckDNS + Caddy)

Asume que el servidor es tu Mac, donde corrés `./start.sh` (backend en `localhost:3000`).
Para internet necesitás HTTPS con certificado de CA reconocida (las apps iOS/Android rechazan self-signed).

---

## Opción A — Cloudflare Tunnel

### A.1 Rápida (probar YA, sin cuenta ni dominio)
URL temporal que cambia en cada arranque.

```bash
brew install cloudflared
```
Terminal 1 (backend):
```bash
cd "/Users/sebas/Documents/Claude/Projects/App Parejas/backend"
./start.sh
```
Terminal 2 (túnel):
```bash
cloudflared tunnel --url http://localhost:3000
```
Imprime una URL `https://algo.trycloudflare.com` con HTTPS válido. Usala en el navegador del celular y como `baseURL` de las apps. Al cerrar `cloudflared`, la URL muere.

### A.2 Estable (URL fija; requiere cuenta gratis + un dominio agregado a Cloudflare)
```bash
cloudflared tunnel login
cloudflared tunnel create parejas
cloudflared tunnel route dns parejas app.tudominio.com
```
`~/.cloudflared/config.yml`:
```yaml
tunnel: parejas
credentials-file: /Users/sebas/.cloudflared/<ID-del-tunel>.json
ingress:
  - hostname: app.tudominio.com
    service: http://localhost:3000
  - service: http_status:404
```
Backend (`./start.sh`) + túnel:
```bash
cloudflared tunnel run parejas
```
URL fija: `https://app.tudominio.com`.

---

## Opción B — DuckDNS + Caddy

### B.1 Dominio gratis (DuckDNS)
1. duckdns.org → login → crear subdominio, ej. `parejas.duckdns.org`. Anotar el **token**.
2. Apuntar a tu IP pública (autodetecta). Para mantenerlo si tu IP cambia, cron periódico:
   ```bash
   curl "https://www.duckdns.org/update?domains=parejas&token=TU_TOKEN&ip="
   ```

### B.2 Router
- IP privada fija para el servidor (DHCP reservation).
- Port forwarding: **80 → IP-del-servidor:80** y **443 → IP-del-servidor:443** (ambos hacia **Caddy**, NO hacia 3000).

### B.3 Caddy
```bash
brew install caddy
```
`Caddyfile`:
```
parejas.duckdns.org {
    reverse_proxy localhost:3000
    header Strict-Transport-Security "max-age=31536000"
}
```
Terminal 1: `./start.sh` (backend :3000). Terminal 2 (sudo por puertos 80/443):
```bash
sudo caddy run --config ./Caddyfile
```
Caddy emite el certificado de Let's Encrypt solo. URL: `https://parejas.duckdns.org`.

> Algunos ISP residenciales bloquean el 80/443 entrante. Si Caddy no consigue el certificado, suele ser eso → usá Cloudflare Tunnel.

---

## Comparación

| | Cloudflare Tunnel | DuckDNS + Caddy |
|---|---|---|
| Port forwarding | No | Sí (80 y 443) |
| IP pública fija | No | No (DuckDNS actualiza) |
| Funciona si el ISP bloquea puertos | Sí | No |
| Necesita dominio | Solo para URL estable | Sí (gratis) |
| Certificado | Cloudflare | Let's Encrypt (auto) |
| Rapidez de arranque | Minutos | Más pasos |
| Control extremo a extremo de la red | No (pasa por Cloudflare) | Sí |

---

## Preguntas frecuentes

### ¿Cloudflare es gratis?
Sí. El servicio **Cloudflare Tunnel** (`cloudflared`) es gratuito, tanto el túnel rápido (`trycloudflare.com`) como el túnel con nombre. La cuenta de Cloudflare es gratis.
- El **túnel rápido (A.1)** no necesita dominio ni pago: gratis total.
- El **túnel estable (A.2)** necesita un **dominio** agregado a Cloudflare. Agregar y gestionar el dominio en Cloudflare es gratis, pero **registrar** un dominio cuesta (~10 USD/año en cualquier registrador). Si no querés pagar dominio, usá A.1.

### En DuckDNS + Caddy, ¿el port forwarding del 443 va a 443 o a 3000?
A **443**, hacia Caddy. El flujo es:

```
Internet (HTTPS 443) → Router → Caddy en el servidor (puerto 443, termina TLS)
                                      → reverse_proxy interno → Node en localhost:3000
```

- Router: externo **80 → servidor:80** y externo **443 → servidor:443** (los dos a Caddy).
- El **3000 es interno**: Caddy lo alcanza solo, dentro del servidor. **No** se hace port forwarding al 3000.
- Si reenviaras 443 → 3000, el tráfico HTTPS llegaría directo al Node (que habla HTTP plano en 3000, sin certificado) y fallaría. Por eso 443 va a Caddy, y Caddy habla con el 3000.

(Alternativa sin Caddy: si usás HTTPS directo en Node con `SSL_CERT_FILE`/`SSL_KEY_FILE` y `PORT=443`, ahí sí reenviás 443 → servidor:443 directo al Node, porque en ese caso el Node es quien termina el TLS.)
