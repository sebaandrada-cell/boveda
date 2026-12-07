# Despliegue del backend con HTTPS

El backend necesita estar en internet con **HTTPS** (las apps en producción no deben usar HTTP en claro). Acá tenés dos caminos. **Recomendado: Opción A (Fly.io)** — el más simple, con HTTPS automático y sin administrar servidor.

> ⚠️ Lo que requiere acción tuya está marcado con 👉. No puedo desplegar a internet por vos: hace falta tu cuenta, tu dominio y tus credenciales.

---

## Antes de empezar (ambas opciones)

Generá la clave maestra de cifrado (32 bytes en hex). **Guardala en un gestor de secretos; si se pierde, el contenido cifrado es irrecuperable.**

```bash
node -e "console.log(require('crypto').randomBytes(32).toString('hex'))"
```

---

## Opción A — Fly.io (recomendada)

HTTPS automático, deploy con un comando, volumen persistente para la base y los blobs cifrados.

1. 👉 Instalá la CLI y creá cuenta:
   ```bash
   curl -L https://fly.io/install.sh | sh
   flyctl auth signup        # o: flyctl auth login
   ```
2. 👉 Desde `backend/`, lanzá la app (sin desplegar todavía):
   ```bash
   cd backend
   flyctl launch --no-deploy        # detecta el Dockerfile y el fly.toml
   ```
   Si te pregunta, **no** crees base de datos administrada (usamos SQLite en el volumen). Ajustá el nombre de la app y la región en `fly.toml` si hace falta.
3. 👉 Creá el volumen persistente (debe llamarse igual que en `fly.toml`):
   ```bash
   flyctl volumes create parejas_data --size 1   # 1 GB
   ```
4. 👉 Cargá los secretos (no van en la imagen). Generá también un `JWT_SECRET`:
   ```bash
   flyctl secrets set MASTER_KEY=<clave_maestra> JWT_SECRET=<otra_clave_aleatoria>
   ```
5. 👉 Desplegá:
   ```bash
   flyctl deploy
   ```
6. Tu API queda en `https://app-parejas.fly.dev` (o tu dominio). Probá:
   ```bash
   curl https://app-parejas.fly.dev/health     # -> {"ok":true}
   ```

---

## Opción B — VPS propio (Docker + Caddy)

Más control (~5 USD/mes en DigitalOcean/Hetzner). Caddy gestiona el certificado HTTPS de Let's Encrypt solo.

1. 👉 Creá un VPS (Ubuntu) e instalá Docker + Docker Compose.
2. 👉 Apuntá un dominio a la IP del VPS: registro **A** `api.tudominio.com → IP`.
3. 👉 Editá `backend/deploy/Caddyfile` y reemplazá `api.tudominio.com` por tu dominio.
4. 👉 Creá `backend/deploy/.env` con las claves (no lo subas al repo):
   ```bash
   printf "MASTER_KEY=%s\nJWT_SECRET=%s\n" "<clave_maestra>" "<otra_clave>" > backend/deploy/.env
   ```
5. 👉 Levantá todo:
   ```bash
   cd backend/deploy
   docker compose up -d --build
   ```
6. Caddy emite el certificado automáticamente. Probá:
   ```bash
   curl https://api.tudominio.com/health        # -> {"ok":true}
   ```

---

## KMS real para la clave maestra (recomendado en producción)

Por defecto (`KMS_PROVIDER=local`) la KEK se deriva de `MASTER_KEY`. Para mayor seguridad, el backend ya soporta **AWS KMS** (`src/kms.js`): la KEK vive en el HSM de AWS, nunca sale de ahí y cada operación queda auditada.

1. 👉 Creá una clave simétrica en AWS KMS y anotá su `KeyId` (ARN).
2. 👉 Agregá el SDK a la imagen (se importa de forma perezosa, solo si usás AWS):
   ```bash
   cd backend && npm install @aws-sdk/client-kms
   ```
3. 👉 Configurá las variables (Fly: `flyctl secrets set ...`; VPS: en `deploy/.env`):
   ```bash
   KMS_PROVIDER=aws
   KMS_KEY_ID=arn:aws:kms:<region>:<cuenta>:key/<id>
   AWS_REGION=<region>
   # + credenciales del rol/usuario con permiso kms:Encrypt/kms:Decrypt
   ```
   Con `KMS_PROVIDER=aws` **no** hace falta `MASTER_KEY` (el guard de arranque lo tiene en cuenta).

> Nota sobre el modelo E2EE: en el modo E2EE puro las **fotos** se cifran con la DEK del cliente (sellada con claves públicas), así que el KMS protege otros secretos del servidor, no el contenido. El KMS no cambia la propiedad de "el servidor no puede descifrar las fotos". Ver `docs/SECURITY-REVIEW.md` y el ADR de E2EE puro.

## Requisitos de arranque (importante)

Desde esta versión, con `NODE_ENV=production` el server **aborta** si los secretos críticos no están bien configurados (evita desplegar inseguro):

- `JWT_SECRET` debe estar definido y tener **≥16 caracteres**.
- Con `KMS_PROVIDER=local` (default), `MASTER_KEY` debe ser **64 hex** (32 bytes).
- Con `KMS_PROVIDER=aws`, alcanza con la config de KMS de arriba.

La imagen Docker ya fija `NODE_ENV=production` y copia el cliente web (`public/`), que se sirve en `/`.

## Conectar las apps

La URL ya está parametrizada por tipo de build (local en debug, producción en release). Tras desplegar, poné **tu** dominio en la rama de producción:

- **iOS** — en `ios/AppParejas/API.swift`, rama `#else` (RELEASE):
  ```swift
  static let baseURL = URL(string: "https://app-parejas.fly.dev")!
  ```
  En DEBUG usa `http://localhost:3000` (simulador). En un iPhone físico de pruebas, cambiá esa rama por la IP LAN de tu Mac.

- **Android** — en `android/app/build.gradle.kts`, build type `release`:
  ```kotlin
  buildConfigField("String", "BASE_URL", "\"https://app-parejas.fly.dev\"")
  ```
  En `debug` usa `http://10.0.2.2:3000` (emulador → host), permitido por `res/xml/network_security_config.xml`. `Api.kt` lee `BuildConfig.BASE_URL` automáticamente.

Producción usa HTTPS en ambas plataformas; el tráfico en claro queda restringido solo al backend local de desarrollo (ATS `NSAllowsLocalNetworking` en iOS; `network_security_config` en Android). No hace falta tocar nada más para release.

---

## Checklist de producción

- [ ] `MASTER_KEY` en gestor de secretos, con respaldo seguro (su pérdida = datos irrecuperables).
- [ ] Migrar la clave maestra a un KMS/HSM real (no variable de entorno) para mayor seguridad.
- [ ] Backups del volumen `/data` (recordá: borrar la clave de una bóveda hace su contenido ilegible aunque el blob esté en un backup — eso es intencional).
- [ ] Reemplazar el bearer token del MVP por OAuth/JWT con expiración.
- [ ] Verificación de edad robusta y revisión legal por mercado.
- [ ] Monitoreo del endpoint `/health` y alertas.
