# ADR-001 — Migración a E2EE puro (custodia de clave en el cliente)

- **Estado:** propuesto
- **Fecha:** 2026-06-11
- **Contexto:** BÃ³veda. Hoy el cifrado lo gestiona el servidor (envelope encryption con KMS).

## Contexto

En el modelo actual, el servidor puede desenvolver la DEK de la bóveda (vía KMS) y, por lo tanto, técnicamente podría leer las fotos. Esto es un compromiso pragmático que simplifica el MVP, pero para contenido íntimo el objetivo ideal es **E2EE puro**: que el servidor nunca pueda descifrar, ni aunque quisiera o fuera comprometido.

## Decisión propuesta

Mover la custodia de la clave de bóveda (DEK) al **cliente**. El servidor pasa a almacenar únicamente datos cifrados que no puede abrir.

### Modelo de claves

1. Cada usuario tiene un par de claves asimétricas (ej. X25519). La privada nunca sale del dispositivo (se guarda en Keychain / Keystore).
2. Cada bóveda tiene una DEK simétrica (AES-256) generada en el cliente.
3. La DEK se entrega a cada integrante **envuelta con su clave pública**. El servidor guarda esas copias envueltas (una por integrante) sin poder abrirlas.
4. Las fotos se cifran en el dispositivo con la DEK **antes** de subir. El servidor solo recibe bytes cifrados.
5. Al ver, el cliente descarga el blob cifrado, desenvuelve la DEK con su clave privada y descifra localmente.

### Emparejamiento (intercambio de claves)

- El que invita genera la DEK y la guarda envuelta con su propia clave pública.
- Al aceptar, ambos intercambian claves públicas (a través del servidor) y el que invita envía la DEK envuelta con la clave pública del segundo integrante.
- Idealmente, verificación de huella (fingerprint) fuera de banda para prevenir man-in-the-middle.

### Borrado unilateral (sigue funcionando)

- El borrado destruye, del lado servidor, todas las copias envueltas de la DEK y los blobs. Sin la DEK envuelta, ningún cliente puede volver a derivarla → crypto-shredding, igual que hoy.
- Matiz nuevo: si un cliente ya tenía la DEK en memoria/caché, hay que asegurarse de borrarla localmente al recibir la señal de destrucción. El borrado del servidor evita *nuevos* accesos; el borrado local cierra la ventana en el dispositivo del que borra.

## Qué cambia

| Componente | Cambio |
|------------|--------|
| Backend | Deja de cifrar/descifrar. Nuevos campos: clave pública por usuario, DEK envuelta por integrante. Los endpoints de subir/ver pasan a mover **solo ciphertext**. KMS deja de tocar la DEK (puede seguir protegiendo otros secretos). |
| iOS | Generación y guarda del par de claves en Keychain (Secure Enclave si aplica), cifrado/descifrado local con CryptoKit. |
| Android | Par de claves en Keystore, cifrado/descifrado local con Tink o las APIs de `javax.crypto` + Keystore. |
| Recuperación | Más difícil: si el usuario pierde el dispositivo y la clave privada, pierde el acceso. Requiere diseño de recuperación (frase de recuperación, backup cifrado opcional). |

## Consecuencias

**A favor**
- El servidor no puede leer el contenido ni siquiera comprometido: máxima privacidad, alineado con la promesa del producto.
- Reduce la superficie legal/regulatoria sobre el operador (no custodia contenido legible).

**En contra**
- Recuperación de cuenta y cambio de dispositivo se complican (hay que sincronizar claves de forma segura).
- Imposible moderar contenido del lado servidor (verificar al subir, no inspeccionar).
- Más complejidad en los tres clientes y en el emparejamiento.
- Multi-dispositivo por usuario exige sincronizar la clave privada de forma segura.

## Plan de migración incremental

1. Agregar claves públicas por usuario y DEK envuelta por integrante, manteniendo el cifrado servidor en paralelo (doble escritura).
2. Implementar cifrado/descifrado en el cliente detrás de un flag.
3. Migrar bóvedas nuevas a E2EE; las viejas se recifran en el cliente al abrirse.
4. Quitar el cifrado del servidor cuando el 100% esté migrado.

## Alternativa considerada

Mantener el modelo gestionado por servidor con KMS (actual). Más simple y con mejor recuperación/moderación, pero el servidor sigue siendo capaz de descifrar. Aceptable para el MVP; no para la versión que prometa privacidad máxima.
