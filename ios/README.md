# Bóveda para iPhone

SwiftUI, iOS 17 o posterior. Hace lo mismo que la app Android 0.29.0, con las diferencias de abajo. No está publicada:
para la App Store hace falta una cuenta de Apple Developer de pago.

## Abrirla

```bash
brew install xcodegen
cd ios && xcodegen generate && open AppParejas.xcodeproj
```

`xcodegen` crea también los textos (con `herramientas/textos.py`) y el `Info.plist`. Ninguno de los dos se versiona.

En Debug la app busca el servidor en `http://localhost:3000`, que en el simulador es el Mac (`cd backend && npm start`). En
Release usa el de producción. Para un iPhone de verdad con el servidor del Mac, cambia `API.baseURL`.

## Dónde está cada cosa

| Archivo | Qué hace |
|---|---|
| `AppParejasApp.swift` | Qué pantalla toca, y la cortina que tapa la app al salir y pide desbloquear |
| `Session.swift` | Estado: cuenta, grupos, claves del grupo abierto y fotos que se suben |
| `API.swift` | HTTP y datos del servidor |
| `Crypto.swift`, `Keychain.swift` | Cifrado (`docs/E2EE-SPEC.md`) y lo que se guarda en el llavero |
| `News.swift` | Avisos sin contenido: la tarea en segundo plano y la notificación |
| `Logic.swift` | Reglas sin pantallas ni red, las mismas que en Android |
| `AccountViews.swift`, `GroupsView.swift` | Cuenta y lista de grupos |
| `VaultView.swift`, `ViewerView.swift`, `GroupSheets.swift` | Dentro de un grupo |
| `Design.swift`, `Textos.swift` | Colores, piezas y textos |

Los textos salen de los `strings.xml` de Android. Para cambiar uno se cambia allí; lo que en iPhone es distinto está en
`herramientas/textos-ios.json`. Si el código usa un texto que falta en español o en inglés, el proyecto no se genera.

## Probarla

GitHub Actions (`.github/workflows/ios-build.yml`) compila en Release y pasa tres cosas en el simulador, con el servidor de
`tools/prueba-android/servidor.mjs`:

- `LogicTests`, `CryptoTests`, `KeyShareTests`: las reglas y los vectores de Android y de `docs/E2EE-SPEC.md`.
- `FlowTests`: una cuenta entera contra el servidor, sin pantallas. Incluye los avisos, sacar a alguien, el cambio de clave, abrir fotos
  cifradas con la clave anterior y recuperar la cuenta en otro teléfono.
- `RecorridoTests`: la app como la usaría una persona, con una captura de cada pantalla.

El simulador no lanza tareas en segundo plano: para probar los avisos, la app de Debug mira al salir si se abre con
`-mirar_al_salir YES`. Tampoco cubre: cámara, Face ID, correo real, avisar de una captura ni qué se ve en el selector de apps.

## Diferencias con Android

- **Capturas de pantalla.** iOS no deja bloquearlas. Si alguien captura una foto destapada, la app avisa al grupo. Mientras
  se graba o se comparte la pantalla, el visor no enseña fotos.
- **Google y Apple.** No están. Quien creó la cuenta con Google entra con ese correo tras elegir una contraseña en «Olvidé mi
  contraseña».
- **Invitaciones.** El enlace no abre la app: se pega, o se pega el mensaje entero, en «Código de invitación».
- **Código de recuperación.** Se copia. No hay botón para guardarlo en el gestor de contraseñas.
- **Avisos.** Android pregunta cada media hora, más o menos. En iPhone decide el sistema: puede tardar horas, y no mira nada en
  modo de bajo consumo, con la actualización en segundo plano desactivada o si se cierra la app desde el selector. Que lleguen
  al momento exige pasar por Apple (APNs), con cuenta de pago y cambios en el servidor.
- **Recuperar la sesión en un móvil nuevo** (0.30.0). No está: se entra con correo y contraseña.
