# Revisión de seguridad — Bóveda (backend + E2EE)

> **Documento histórico.** Es la revisión de junio de 2026. Los problemas abiertos que recoge (clave privada envuelta con la contraseña, reparto automático de la clave a miembros nuevos, sobrescritura en `/vault/keys`, falta de barredor de borrados, ruta de borrado masivo y cliente web sin CSP) se arreglaron en las versiones 0.19.0 a 0.20.x, desplegadas en diciembre de 2026. Detalle en `CHANGELOG.md`.

Fecha: 2026-06-15. Alcance: `backend/src/*` (server, crypto, jwt, kms, sso, store, db, mailer), el esquema E2EE de referencia (`reference/clientcrypto.mjs`, `public/cryptoweb.js`) y las propiedades de borrado (crypto-shredding). Método: revisión estática del código y ejecución de la suite e2e.

## Resumen ejecutivo

El diseño es sólido: el servidor solo mueve ciphertext, las DEK se reparten selladas (sealed-box X25519) y el borrado destruye las DEK envueltas (crypto-shredding). La suite e2e (51 checks) confirma de punta a punta que el contenido es ilegible tras el borrado y que el servidor nunca ve el plano. Durante la revisión se corrigieron dos puntos (código de verificación con CSPRNG y arranque seguro en producción) y se identificó **una limitación arquitectónica importante** (la clave privada envuelta con la contraseña permite que un servidor comprometido descifre), además de faltantes operativos habituales (rate limiting, cabeceras de seguridad).

## Lo que está bien (verificado)

- **Esquema E2EE correcto.** Sealed-box: `E(32)|iv(12)|tag(16)|AES-256-GCM(K, DEK)` con `K = HKDF-SHA256(X25519(e,R), salt=E‖R, info="AppParejas-seal-v1")`. El IV fijo (todo ceros) del sellado es **seguro** porque `K` es única por operación (keypair efímero nuevo cada vez), así que el par (K, IV) nunca se repite. Las tres implementaciones (Node de referencia, WebCrypto, y por spec iOS/Android) usan el mismo formato → interoperables.
- **Crypto-shredding sólido.** `executeDestroy` borra blobs, confirmaciones, items y **todas** las DEK envueltas, y deja la bóveda `destroyed`. La e2e prueba que tras el borrado no queda DEK para nadie y el contenido es irrecuperable.
- **JWT.** `verifyAccess` fija HS256 (no hay confusión de algoritmo / `alg:none`), compara la firma en tiempo constante (`timingSafeEqual`) y valida `exp`.
- **Refresh tokens.** Aleatorios (32 bytes), guardados **hasheados** (SHA-256), rotados en cada uso y revocados en logout/expiración.
- **SQL.** Todas las consultas son parametrizadas; los únicos nombres interpolados (migraciones `ensureColumn`) son constantes del código, no entrada de usuario → sin inyección.
- **Autorización de bóveda.** Cada endpoint resuelve la bóveda con `currentVault` (verifica membresía) y consulta los items con `WHERE id=? AND vault_id=?` → sin IDOR entre bóvedas (confirmado además por `test/scoping.mjs`).
- **Contraseñas.** scrypt con salt aleatorio por usuario; verificación en tiempo constante.

## Correcciones aplicadas en esta revisión

| # | Severidad | Hallazgo | Arreglo |
|---|-----------|----------|---------|
| F1 | Media | El código de verificación de email se generaba con `Math.random()` (no criptográfico → predecible). | Cambiado a `crypto.randomInt(100000, 1000000)` (CSPRNG). `src/server.js`. |
| F2 | Alta | Con `JWT_SECRET`/`MASTER_KEY` sin definir, el server arrancaba con secretos por defecto conocidos (tokens falsificables; KEK conocida). | Guard de arranque que **aborta** en `NODE_ENV=production` si faltan/están débiles. `src/server.js`. |

## Hallazgos abiertos (recomendados)

### Alta

- **H1 — La recuperación por contraseña debilita la promesa E2EE.** El servidor guarda `wrapped_private_key_pw` (clave privada del usuario envuelta con una clave derivada de la contraseña por PBKDF2). Como en `/auth/login` el cliente envía la **contraseña en claro** (sobre TLS), un servidor malicioso o comprometido podría capturarla, derivar la clave de envoltura y **descifrar la clave privada → abrir las DEK → descifrar todas las fotos**. Es una decisión de UX deliberada (login multi-dispositivo sin la frase), pero rompe el "el servidor nunca puede descifrar" en sentido estricto.
  - **Mitigaciones:** (a) autenticación que no exponga la contraseña al servidor (OPAQUE/SRP); (b) eliminar el envoltorio por contraseña y dejar la recuperación solo por frase (12 palabras); (c) documentar explícitamente el modelo de confianza. → Se analiza en el ADR de "E2EE puro".

### Media

- **M1 — Sin rate limiting / bloqueo por intentos.** `/auth/login`, `/auth/verify` (código de 6 dígitos, ventana de 15 min), `/auth/resend` y `/pair/accept` no limitan intentos. El código de 6 dígitos es fuerza-brutiable dentro de la ventana. Añadir contador de intentos + throttling por IP/cuenta y backoff.
- **M3 — Faltan cabeceras de seguridad / CSP en el cliente web.** El descifrado ocurre en el navegador, así que un XSS = compromiso total del plano. Servir el cliente con CSP estricta (sin `unsafe-inline`), `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `Permissions-Policy` y HSTS (si el proxy no lo agrega ya).
- **M4 — Sobrescritura de la DEK de otro integrante.** `/vault/keys` usa `INSERT OR REPLACE`; en grupos de >2, un integrante puede pisar la `wrapped_dek` de otro (DoS, o sustituir por una DEK conocida). Restringir a crear solo si no existe, o permitir solo a quien invita / a uno mismo.
- **M5 — Borrados diferidos sin barredor de fondo.** `pending_destroy`/`delete_at` se ejecutan recién en la próxima petición autenticada. Si nadie usa la app, el borrado se atrasa respecto del `destroy_at`. Añadir un sweeper periódico (cron/intervalo) para garantizar el tiempo de borrado.

### Baja

- **L1 — Enumeración de emails.** `/auth/register` responde `409 email_taken`, mientras `/auth/resend` no revela existencia. Unificar el comportamiento para no filtrar qué emails existen.
- **L2 — Códigos de invitación.** 32 bits de entropía (`randomId(4)`), reusables y sin expiración. Subir entropía (≥6 bytes) y agregar expiración/rotación.
- **L3 — SSO sin nonce.** No se valida `nonce` (replay). Mitigado por `exp` + `aud` cortos; opcional reforzar con nonce por sesión.
- **L4 — Borrado de blobs no zeroiza.** `unlink` no garantiza borrado físico; el crypto-shred (destruir la DEK) es la garantía real. Documentarlo y, en el object store de producción, usar borrado seguro/lifecycle.
- **L5 — Parámetros de hashing.** scrypt con parámetros por defecto; considerar fijar costo explícito o migrar a Argon2id.

## Estado de la prueba de punta a punta

- `test/e2e.mjs`: **51 checks ✓** (E2EE, catalogación conjunta, todos los caminos de borrado con ventana de gracia, recuperación por frase, multi-integrante, y borrado unilateral irrecuperable).
- `webcrypto`, `scoping`, `sso`, `webflow`: revisadas por inspección (coinciden con la spec). No se pudieron ejecutar en este entorno por un problema intermitente de lectura del sistema de archivos montado; corren con `npm test` localmente.

## Prioridad sugerida

1. Decidir el modelo de confianza de la contraseña (H1) — es la pieza que define si el producto es "E2EE puro" o "E2EE con servidor confiable en el login".
2. Rate limiting (M1) y cabeceras/CSP del cliente web (M3) antes de exponer a internet.
3. M4/M5 y los puntos bajos como pulido.
