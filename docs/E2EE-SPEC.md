# Especificación de interoperabilidad E2EE

Las tres plataformas (servidor de referencia en Node, iOS, Android) deben producir bytes idénticos para interoperar. La implementación canónica está en `backend/reference/clientcrypto.mjs` y verificada por `backend/test/e2e.mjs`.

## Primitivas

- **Acuerdo de claves:** X25519 (Curve25519 ECDH).
- **Derivación:** HKDF-SHA256.
- **Cifrado simétrico:** AES-256-GCM.
- **Codificación en tránsito/almacenamiento:** Base64 estándar para claves y DEK envueltas; los blobs de foto van como bytes crudos (`application/octet-stream`).

## Claves de usuario

Cada usuario genera un par X25519. La clave privada **nunca** sale del dispositivo (Keychain en iOS, Keystore/EncryptedSharedPreferences en Android). La pública se sube al servidor como Base64 de los 32 bytes crudos (en JWK X25519 es el campo `x`, convertido de base64url a base64 estándar).

## DEK (Data Encryption Key)

Clave AES-256 (32 bytes aleatorios) por bóveda, generada en el cliente. Cifra cada foto.

## Sellado de la DEK para una clave pública (sealed-box)

Para entregar la DEK a un integrante con clave pública `R` (32 bytes):

```
(e, E)  = par X25519 efímero (privada e, pública E de 32 bytes)
shared  = X25519(e, R)                                   // 32 bytes
K       = HKDF-SHA256(ikm = shared,
                      salt = E || R,                     // 64 bytes
                      info = "AppParejas-seal-v1",
                      length = 32)
iv      = 12 bytes en cero                               // seguro: K es única por sello
ct,tag  = AES-256-GCM(key = K, iv = iv, plaintext = DEK)
sealed  = E(32) || iv(12) || tag(16) || ct(32)           // total 92 bytes
```

`sealed` se envía al servidor como Base64. El destinatario lo abre con su clave privada `r` recomputando `shared = X25519(r, E)` y la misma `K` (usando su propia pública como `R`).

### A qué clave pública se sella
Las claves públicas de los demás llegan por el servidor (`GET /vault/members`). Para que no pueda cambiarlas después:

- El servidor fija la clave pública de una cuenta la primera vez (`POST /auth/public-key` devuelve `409 public_key_exists` si ya hay otra).
- Cada teléfono recuerda la primera clave pública que vio de cada integrante (id de la cuenta → clave), en su almacén cifrado. Si el servidor da después otra distinta para esa persona, la app no le sella nada: ni «Dar acceso» ni la rotación, que no se hace mientras esa persona tenga la DEK. Lo avisa en el grupo; la salida es sacarla.
- Para uno mismo se usa la clave pública calculada en el teléfono, nunca la que diga el servidor.
- No se sella para una clave que no mida 32 bytes ni para una de orden bajo (secreto X25519 todo ceros).

Límite: la primera vez que un teléfono ve a alguien se fía de lo que diga el servidor. Las apps no enseñan todavía una huella de la clave para compararla en persona, así que «Dar acceso» protege de un desconocido que entra con el código, no de un servidor que mienta desde el principio.

## Cifrado de foto con la DEK

```
iv      = 12 bytes aleatorios
ct,tag  = AES-256-GCM(key = DEK, iv = iv, plaintext = foto)
blob    = iv(12) || tag(16) || ct
```

`blob` se sube como `application/octet-stream`. El servidor lo guarda y lo devuelve sin tocarlo.

### Miniatura

Desde la 0.26.0, quien sube una foto sube después una miniatura JPEG (400 píxeles de lado corto), hecha en el móvil y cifrada con la misma DEK, la misma versión y el mismo formato de `blob`, con su propio IV:

```
POST /vault/items/:id/thumb    X-Key-Version: la de la foto     // solo quien la subió, una vez, 256 KB como mucho
GET  /vault/items/:id/thumb    // 403 not_accepted_yet como /content; 404 no_thumb si no tiene
```

`hasThumb` en `GET /vault` dice si la tiene. Es opcional: si falta o no se abre, el cliente usa la foto entera. El servidor no puede comprobar que corresponda a la foto. Se borra siempre con ella.

## Notas por plataforma

- **iOS (CryptoKit):** `Curve25519.KeyAgreement` para X25519; `HKDF<SHA256>` con `salt`/`info`; `AES.GCM` con nonce explícito. Atención al orden `tag`/`ct`: CryptoKit usa `combined = nonce + ct + tag`; al construir/parsear el formato de esta spec hay que reordenar a `iv || tag || ct`.
- **Android:** X25519 vía `java.security`/Tink, HKDF-SHA256, AES-GCM (`javax.crypto.Cipher` con `GCMParameterSpec`). El `tag` de GCM va al final en Java; reordenar a `iv || tag || ct`.
- **GCM tag:** 16 bytes (128 bits) en las tres plataformas.

## Vectores de prueba (para validar iOS y Android contra el Node de referencia)

Útiles como tests unitarios en las apps nativas. Todos en hex salvo el sellado en Base64.

**Cifrado de foto (AES-256-GCM, IV fijo de ceros solo para el vector):**

```
DEK   = 00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff
blob  = 000000000000000000000000a6595d1c67f64219a7b1455721d62452ad9d46c1f579866cfe   (iv|tag|ct)
plano = "foto-demo"
```
`decryptPhoto(DEK, blob)` debe dar `"foto-demo"`.

**Sealed-box (abrir una DEK sellada con la clave privada del destinatario):**

```
recipiente_priv (d) = a0de07f704ba0c0cce59dc6a45c92825dfa222f377b44e6352b80d993778b77d
recipiente_pub      = 857b32dbea5ee3cd9a2e59db91a7e9a9856e6f8f0baa67921625b19800e90a7e
sealed_b64          = m0N5TTSqnnyVYA+ofMezQkuT+DnKWV72jUxnKZf1kCgAAAAAAAAAAAAAAABtG0dLW4ne6GXwTAdmN8FJPvRseYpdTzQoU7kCxkC9pwyv+98/o8kXuWcTncglmlI=
```
`open(sealed_b64, recipiente_priv)` debe devolver la DEK del vector de foto. (El sellado no es determinista por la clave efímera; este blob fue generado una vez con la implementación de referencia.)

## Recuperación de cuenta (código de recuperación)

Para no perder el acceso si se pierde el dispositivo, el cliente puede subir su **clave privada envuelta** con un código de recuperación. El servidor la guarda pero no puede abrirla.

```
secreto   = 16 bytes aleatorios         // se enseña como texto, ver «Cómo se escribe»
wrapKey   = HKDF-SHA256(ikm = secreto, salt = "AppParejas-recovery-v1", info = "", len = 32)
wrappedPriv = iv(12) | tag(16) | AES-256-GCM(wrapKey, iv, privadaX25519_32)
```

`wrappedPriv` (Base64) se sube con `POST /auth/recovery`. En un dispositivo nuevo: el usuario inicia sesión, baja `wrappedPriv` con `GET /auth/recovery`, escribe el código → deriva `wrapKey` → desenvuelve la clave privada → recupera el acceso a todas las DEK existentes.

**Cómo se escribe.** Android (desde la 0.25.0) e iOS enseñan los 16 bytes en base32 de Crockford (`0123456789ABCDEFGHJKMNPQRSTVWXYZ`), del bit más alto al más bajo y con dos bits a cero al final: 26 caracteres en grupos de cuatro separados por guiones. Al leerlo se ignoran espacios, guiones y mayúsculas, `O` vale `0`, `I` y `L` valen `1`, y si los dos últimos bits no son cero el código no es válido. También se acepta el formato anterior, Base64 (22 caracteres, con o sin `==`). El cliente web de referencia, que no se sirve en producción, usa 12 palabras BIP39 para los mismos 16 bytes. Solo cambia la escritura: la derivación de `wrapKey` es la misma.

```
secreto = 000102030405060708090a0b0c0d0e0f
código  = 000G-40R4-0M30-E209-185G-R38E-1W
Base64  = AAECAwQFBgcICQoLDA0ODw==            // formato anterior
```

En Android el código sin guardar queda en el teléfono, cifrado con el Keystore, hasta que la persona dice que lo guardó. Puede copiarlo (marcado como contenido sensible) o guardarlo en su gestor de contraseñas con Credential Manager; en ese caso queda donde ese gestor lo sincronice.

**Recuperar la sesión no recupera la clave.** Desde la 0.30.0, Android deja en los servicios de Google Play una llave WebAuthn (Restore Credentials) con la que un móvil nuevo inicia sesión solo. Es un par P-256 aparte, sin relación con la clave X25519. Nunca se le añade la clave privada, la DEK ni el código de recuperación: hacerlo daría a quien controle esa copia acceso a las fotos. Tras entrar así, el móvil no tiene la clave de la cuenta y pide el código, igual que al entrar con la contraseña.

## Sacar a un integrante: rotación de la DEK

Cuando alguien sale del grupo (lo sacan con `POST /vaults/:id/members/:userId/remove`, se va con `POST /vaults/:id/leave` o borra su cuenta), el servidor borra su DEK envuelta, sus confirmaciones y los códigos de invitación del grupo, y marca el grupo con `rekey_needed`. Desde ese momento no acepta fotos nuevas (`409 rekey_required`) hasta que un integrante que tiene la DEK la rote:

```
DEK'        = 32 bytes aleatorios                         // versión v+1
sealed_i    = seal(DEK', pub_i)                           // para cada integrante que tenía la DEK v (ni uno más)
wrappedPrev = iv(12) | tag(16) | AES-256-GCM(DEK', iv, DEK)   // mismo formato que una foto; plano = DEK v (32 bytes)
POST /vault/rotate  { fromVersion: v, keys: [{userId, wrappedDek: sealed_i}], prevWrapped: base64(wrappedPrev) }
```

El servidor solo acepta la rotación si `fromVersion` es la versión vigente y `keys` cubre exactamente a quienes tenían la DEK; si dos móviles rotan a la vez, el segundo recibe `409` y vuelve a pedir su clave. Al rotar se borran los códigos de invitación (su blob lleva la DEK anterior). Quien estaba esperando la clave la sigue recibiendo a mano con «Dar acceso».

**Fotos de quien sale.** Si lo sacan o borra su cuenta, el servidor borra las fotos que subió (fila y blob) para todo el grupo. Si se va él, `POST /vaults/:id/leave` acepta `{ deletePhotos: true | false }`; sin el campo se conservan (apps hasta la 0.21.0, que avisan de eso). El borrado es inmediato, sin ventana de gracia. Las copias de seguridad las conservan cifradas durante su plazo.

**Versiones.** Cada foto guarda la versión de la DEK con que se cifró (`items.keyVersion`). La subida manda `X-Key-Version`; «Dar acceso» (`POST /vault/keys`) y la clave del código (`POST /vaults/:id/invite/key`) mandan `keyVersion`. Si no coincide con la vigente, `409 stale_key`. Sin versión solo se acepta en grupos con versión 0 (apps anteriores a 0.21.0).

**Fotos anteriores.** `GET /vault/key/chain` devuelve `[{version, wrappedPrev}]`, donde `wrappedPrev` de la versión `v` es la DEK `v-1` cifrada con la DEK `v`. Con la DEK vigente el cliente baja eslabón a eslabón hasta la versión de la foto. La cadena no sirve sin la DEK vigente, que quien salió nunca recibe.

**Qué protege y qué no.**
- Quien sale pierde en el acto el acceso del servidor a todo el grupo (fotos viejas y nuevas): ya no es integrante y el servidor no le sirve nada.
- Las fotos subidas después de la rotación van con una DEK que nunca tuvo. Aunque consiga los blobs (servidor comprometido, una copia de seguridad), no puede abrirlas.
- Lo que ya vio, descargó o capturó, y la DEK anterior si la sacó de su móvil, no se pueden revocar. Con esa DEK y los blobs viejos (por ejemplo, desde una copia de seguridad del servidor) podría abrir las fotos anteriores a su salida. Re-cifrar las fotos antiguas no lo evitaría para lo que ya tuvo en el móvil, así que no se hace.

**Vector de cadena** (AES-256-GCM, IV de ceros solo para el vector):

```
DEK v1      = 00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff
DEK v0      = ffeeddccbbaa99887766554433221100ffeeddccbbaa99887766554433221100
wrappedPrev = AAAAAAAAAAAAAAAAhQMHwLJqsZ49NxOD2yiIbjQc72Jjt3qJ5jDcei/a4qnt3TEJPOC9UUfFEu+h2qLJ
```
`decryptPhoto(DEK v1, base64decode(wrappedPrev))` debe dar la DEK v0.

## Enlace de invitación y QR

El código completo son 24 caracteres: 8 que conoce el servidor (`id`) y 16 con el secreto que abre la clave del grupo. Desde la 0.25.0 se manda como enlace, y el QR lleva ese mismo enlace:

```
https://sebaandrada-cell.github.io/boveda-web/i/#<id>-<secreto>
```

- El código va en el fragmento (detrás de `#`), que el navegador no envía. GitHub Pages, que aloja la página, y el servidor de Bóveda no lo reciben. La página no carga nada de fuera ni guarda nada.
- La página no está en el servidor de Bóveda a propósito: si lo estuviera, quien lo controlase podría cambiarla para leer el secreto. Quien controle la página sí podría leer los enlaces que se abran desde entonces; el código escrito a mano o dictado no pasa por ella.
- Su botón abre `boveda://invite/<código>` con el paquete de la app fijado, para que no lo reciba otra app con el mismo esquema. No se usa el «referrer» de Play: Google vería el secreto.
- La app no entra sola en el grupo: pregunta, y solo con la sesión abierta, desbloqueada y la clave de la cuenta comprobada.
- Para entrar hay que demostrar que se tiene el código completo (desde la 0.31.0). `prueba = HKDF-SHA256(ikm = secreto, salt = "AppParejas-invite-join-v1", info = id, 32 bytes)`. Quien invita sube `joinHash = SHA-256(prueba)` junto al blob (`POST /vaults/:id/invite/key`), y quien entra manda `proof` en `POST /pair/accept`; sin ella, o con otra, `403 proof_required`. El servidor no puede sacar la prueba de su hash (el secreto tiene 80 bits) ni el secreto de la prueba. Un código creado por una app anterior no lleva `joinHash` y se acepta sin prueba hasta que el servidor arranque con `INVITE_PROOF_REQUIRED=1`. Vector: secreto `00 01 … 09`, id `AB12CD34` → prueba `7OKrEk9IBO0u5LQ3kWHoc9Ct8EHBvzwI+nLXzgdAhck=`, `joinHash` `+FEDYakW/boCyEum45LE/0ZuExsoUUIOnwMTm0xqPO4=`.
- Quien tenga el enlace puede entrar mientras valga (7 días como mucho, `expiresAt` en `GET /vaults/:id/invite`) o hasta que se anule.

## Ver una foto

Cada integrante acepta cada foto para sí (`POST /vault/items/:id/confirm`). Hasta entonces `GET /vault/items/:id/content` le contesta `403 not_accepted_yet`. No espera a los demás. Quien sube la foto ya la ha aceptado. `status` en `GET /vault` es el de quien pregunta: `shared` si la aceptó, `pending` si no. Es una regla del servidor, no criptográfica: todos los integrantes tienen la DEK.

## Anular un código de invitación

`DELETE /vaults/:id/invite` (cualquier integrante) borra el código y su blob al momento; el siguiente `GET /vaults/:id/invite` crea otro. Desde la 0.31.0 la app manda `?rotate=1`: si el código llevaba el blob con la DEK, el grupo queda pendiente de rotarla y la app rota antes de enseñar el código nuevo. Así, lo que se suba después no se abre con lo que llevaba el código anulado. Las fotos anteriores siguen cifradas con la DEK de entonces. Un código que caduca solo no rota la DEK.

## Por qué el borrado sigue siendo irreversible

El servidor solo guarda las DEK **envueltas** (una por integrante) y los blobs cifrados. El borrado elimina todas las DEK envueltas y los blobs. Sin ninguna DEK envuelta, ningún cliente puede volver a derivar la DEK → el contenido es irrecuperable (crypto-shredding), incluso si un blob sobreviviera en un backup.

**Copias de seguridad.** Una copia hecha antes del borrado conserva a la vez los blobs y las DEK envueltas, así que mientras dure (14 días en el servidor, hasta 61 en la copia externa) el contenido borrado sigue siendo recuperable para quien tenga esa copia **y** la clave privada de un integrante. El servidor no tiene ninguna, y la copia va cifrada entera con age (`backend/deploy/backup.sh` se niega a hacerla en claro), pero el borrado solo es definitivo cuando caducan las copias. La política de privacidad lo dice así.
