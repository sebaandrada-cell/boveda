# HTTPS para el servidor (acceso por internet)

Para usar la app desde internet **necesitás HTTPS con un certificado de una autoridad reconocida** (no self-signed): las apps de iOS/Android rechazan certificados no confiables. Un certificado de CA requiere un **nombre de dominio** (no se emiten para IPs domésticas).

Tres caminos, de más fácil a más control. El servidor Node ya soporta los tres.

---

## Opción A — Túnel de Cloudflare (lo más fácil, sin port forwarding) ⭐

No tenés que abrir puertos en el router ni tener IP fija. Cloudflare te da una URL HTTPS pública y enruta el tráfico a tu servidor por un túnel saliente.

1. Creá una cuenta gratis en Cloudflare y agregá un dominio (o usá uno que ya tengas; hay dominios baratos).
2. Instalá `cloudflared` en el servidor.
3. Corré el backend normal (HTTP local): `./start.sh`
4. Levantá el túnel apuntando al backend:
   ```bash
   cloudflared tunnel --url http://localhost:3000
   ```
   (o un túnel con nombre y DNS propio para una URL estable).
5. Cloudflare te da algo como `https://algo.tudominio.com` con HTTPS válido. Esa es la URL para las apps.

**Ventaja:** sin port forwarding, sin IP pública fija, HTTPS y certificado gestionados por Cloudflare. **Recomendado para empezar.**

---

## Opción B — Caddy como proxy con HTTPS automático (tu escenario: port forwarding)

Caddy obtiene y renueva solo el certificado de Let's Encrypt. El backend queda en HTTP local (`localhost:3000`) y Caddy pone el HTTPS en el 443.

1. **Dominio:** conseguí uno. Gratis y simple: **DuckDNS** (`tudominio.duckdns.org`) apuntando a tu **IP pública**. (Si tu IP cambia, DuckDNS tiene un script para actualizarla.)
2. **Port forwarding** en el router hacia la IP privada del servidor:
   - Puerto **80** → servidor:80 (Caddy lo usa para validar el certificado)
   - Puerto **443** → servidor:443 (HTTPS)
3. Instalá Caddy en el servidor y usá este `Caddyfile` (reemplazá el dominio):
   ```
   tudominio.duckdns.org {
       reverse_proxy localhost:3000
       header Strict-Transport-Security "max-age=31536000"
   }
   ```
4. Corré el backend (`./start.sh`, queda en HTTP local) y Caddy (`caddy run`). Caddy emite el certificado automáticamente.
5. Las apps apuntan a `https://tudominio.duckdns.org`.

> En `backend/deploy/` ya hay un `Caddyfile` y un `docker-compose.yml` si preferís correrlo con Docker.

---

## Opción C — HTTPS directo en Node (si ya tenés certificado)

Si ya tenés un certificado (por ejemplo generado con `certbot` para tu dominio), el backend lo sirve directo, sin proxy:

```bash
SSL_KEY_FILE=/ruta/privkey.pem \
SSL_CERT_FILE=/ruta/fullchain.pem \
PORT=443 ./start.sh
```

El servidor detecta las variables y arranca en HTTPS. Igual necesitás dominio + port forwarding del 443. La renovación del certificado la manejás vos (certbot).

---

## Conectar las apps / el cliente web

Una vez con HTTPS:

- **Cliente web:** se sirve desde el mismo servidor, así que entrás directo a `https://tudominio...`.
- **iOS** (`ios/AppParejas/API.swift`): `static let baseURL = URL(string: "https://tudominio...")!`
- **Android** (`android/.../Api.kt`): `baseUrl = "https://tudominio..."`

Con HTTPS real, quitá los permisos de tráfico en claro de desarrollo: `NSAllowsLocalNetworking` (iOS) y `usesCleartextTraffic` (Android).

## Recomendación

Para arrancar rápido y seguro: **Opción A (Cloudflare Tunnel)** — HTTPS válido, sin tocar el router. Si preferís todo en tu infraestructura: **Opción B (DuckDNS + Caddy)**.
