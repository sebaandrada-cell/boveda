# ADR-002 — Evaluación de E2EE puro (custodia de la clave en el cliente)

Estado: propuesto · Fecha: 2026-06-15 · Relacionado: [ADR-001](ADR-001-e2ee.md), [SECURITY-REVIEW.md](SECURITY-REVIEW.md) (hallazgo H1)

## Contexto

El modelo actual es E2EE: las fotos se cifran en el dispositivo con la DEK de la bóveda y el servidor solo guarda ciphertext y DEK selladas con las claves públicas de cada integrante. La clave privada X25519 de cada usuario se respalda de **dos** formas:

1. **Frase de recuperación** (12 palabras BIP39): el cliente envuelve la clave privada con una clave derivada de la frase. El servidor guarda el envoltorio pero no la frase. Conocimiento cero real.
2. **Contraseña** (`wrapped_private_key_pw`): el cliente envuelve la clave privada con una clave derivada de la contraseña (PBKDF2). Permite "loguearme en otro dispositivo solo con email + contraseña", sin tener que ingresar la frase.

El problema (H1): en `/auth/login` el cliente envía la **contraseña en claro** (sobre TLS) para autenticarse. Un servidor malicioso o comprometido podría capturarla, derivar la clave de envoltura y abrir `wrapped_private_key_pw` → la clave privada → las DEK → **todas las fotos**. Es decir, el modelo actual es "E2EE con servidor confiable en el momento del login", no E2EE puro.

Esto importa especialmente para este producto: la promesa es que ni siquiera el operador puede ver el contenido íntimo. La opción (2) introduce una vía por la que sí podría.

## Drivers de la decisión

- **Garantía de privacidad** acorde a la promesa del producto (operador no puede descifrar).
- **UX de acceso multi-dispositivo y de recuperación** (perder el acceso es catastrófico: contenido irrecuperable).
- **Esfuerzo de implementación** y riesgo de soporte (frases perdidas).

## Opciones

### Opción A — Status quo (frase + contraseña)
Mantener ambos respaldos. Mejor UX (login con contraseña en cualquier dispositivo), pero la garantía E2EE se rompe ante un servidor comprometido. **No recomendado como default** para un producto cuya propuesta es la confidencialidad frente al operador.

### Opción B — E2EE puro con recuperación solo por frase (recomendada)
Eliminar `wrapped_private_key_pw`. La clave privada solo se custodia: (a) en el dispositivo (Keychain / EncryptedSharedPreferences) y (b) envuelta por la frase de recuperación. La contraseña queda **solo para autenticación**, nunca para desbloquear claves; aunque el servidor la capturara, no abre nada.

- Pros: garantía E2EE real con cambios acotados (la frase ya está implementada en `cryptoweb.js`/spec). Mensaje de marketing honesto y fuerte.
- Contras: en un dispositivo nuevo el usuario **debe** ingresar la frase (no alcanza email+contraseña). Más fricción y más riesgo de "perdí la frase → perdí todo".
- Mitigaciones de UX: forzar guardado verificado de la frase al crear la cuenta (ya existe la pantalla), permitir exportar la frase a un gestor de contraseñas, y considerar respaldo opcional en el llavero de iCloud/Google bajo control del usuario.

### Opción C — E2EE puro + autenticación de conocimiento cero (OPAQUE/SRP)
Como B, y además reemplazar el login por un protocolo donde el servidor **nunca** ve la contraseña (OPAQUE o SRP). Cierra incluso la captura de contraseña para cualquier otro fin (p. ej. reuso) y endurece contra phishing del servidor.

- Pros: la garantía más fuerte.
- Contras: mayor esfuerzo (implementar OPAQUE en server + 3 clientes), librería criptográfica adicional, más superficie de prueba.

## Decisión propuesta

Adoptar **Opción B** como el modelo por defecto y objetivo de producto: **E2EE puro con recuperación solo por frase**. Tratar la **Opción C** como evolución posterior (endurecimiento del login) una vez estabilizada B. La Opción A puede ofrecerse, si acaso, como un "modo conveniencia" **explícitamente etiquetado** como que reduce la garantía — pero la recomendación es no incluirlo para no confundir la promesa.

## Plan de migración

1. **Backend**: dejar de exigir/almacenar `wrapped_private_key_pw` (aceptar null; no usarlo en `/auth/login`). Mantener la columna por compatibilidad y limpiarla en una migración posterior.
2. **Clientes**: en dispositivo nuevo, tras login, exigir la frase (`needsRecovery`) en vez de intentar `restoreWithPassword`. La pantalla de restauración ya existe (iOS `RestoreView`, Android `RestoreScreen`).
3. **Onboarding**: reforzar la captura verificada de la frase (checkbox "la guardé" ya presente) y ofrecer "copiar al gestor de contraseñas".
4. **Cuentas existentes**: al primer login tras el cambio, pedir configurar/confirmar la frase; luego borrar `wrapped_private_key_pw`.
5. **Comunicación**: actualizar textos para dejar claro que la frase es la única vía de recuperación y que su pérdida implica perder el contenido (es el costo de que nadie más pueda verlo).

## Consecuencias

- (+) La promesa "ni el operador puede ver tus fotos" se vuelve técnicamente cierta también frente a un servidor comprometido.
- (+) Cambios acotados: la criptografía de frase ya está implementada y testeada (e2e cubre "dispositivo nuevo restaura con la frase").
- (−) Más fricción en acceso multi-dispositivo y mayor riesgo de pérdida irreversible por frase extraviada → necesita UX de respaldo cuidada y mensajes honestos.
- (−) Si más adelante se quiere login sin frase con garantía fuerte, hay que ir a Opción C (OPAQUE/SRP), que es trabajo no trivial.
