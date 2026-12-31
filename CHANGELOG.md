# Changelog

Historial de versiones de Bóveda. La numeración sigue el `versionName`/`versionCode`
del cliente Android (`android/app/build.gradle.kts`); el APK firmado se
publica en GitHub Releases como `Boveda-vX.Y.Z.apk`.

## 0.31.0 (versionCode 41) e iOS 0.3.1, sin publicar
La clave de cada integrante queda fijada.
- El teléfono recuerda la clave pública de cada integrante la primera vez que la ve. Si el servidor da después otra distinta, Bóveda no le entrega la clave del grupo, lo avisa en el grupo y no cambia la clave del grupo mientras esa persona tenga acceso.
- Al cambiar la clave del grupo, la copia propia se sella con la clave del teléfono, no con la que diga el servidor.
- No se sella para una clave pública mal formada o de orden bajo.
- Para entrar a un grupo hay que tener el código completo: la app manda una prueba que sale del secreto del código, y el servidor la comprueba sin conocer el secreto. Los códigos creados con una versión anterior siguen valiendo como hasta ahora.
- Servidor, por desplegar antes que la app: `joinHash` en `POST /vaults/:id/invite/key` y `proof` en `POST /pair/accept`. Quien tenga una versión anterior no puede entrar con un código creado desde la 0.31.0 hasta que actualice.
- Anular una invitación cambia también la clave del grupo.
- Si solo una persona tiene la clave del grupo, la app se lo avisa antes de salir. Si ya no la tiene nadie, lo dice en lugar de dejar a la gente esperando.
- Android: una foto de cámara que quedó a medias se borra del almacenamiento temporal a los 10 minutos, no a la hora.
- Servidor (ya desplegado): la clave pública de una cuenta se fija la primera vez, y un código de 6 dígitos deja de valer al quinto fallo.
- `docs/E2EE-SPEC.md`: apartado «A qué clave pública se sella». El formato de lo cifrado no cambia; Android, iPhone y las versiones anteriores siguen entendiéndose.

## iOS 0.3.0, sin publicar (31/12/2026)
Los avisos y el estilo de Android 0.28.0 y 0.29.0, en iPhone. No cambia el servidor ni el cifrado.
- Mismo estilo: sin cajas, líneas finas y un solo botón relleno por pantalla. «Tengo una invitación» y «Nuevo grupo» enseñan su campo al tocarlos.
- Avisos opcionales, apagados de entrada (menú > «Avisos»). Dicen «Hay novedades» y nada más. La lista marca los grupos con algo nuevo.
- No pasan por Apple: el iPhone pregunta al servidor cuando él decide, así que pueden tardar horas.
- Sin probar en un iPhone de verdad: cada cuánto mira y si llega el aviso con la app cerrada.

## 0.30.0 (versionCode 40)
Recuperar la sesión al cambiar de móvil. Google Play lo exige desde abril de 2027.
- Al configurar un móvil Android nuevo con los datos del anterior, Bóveda se abre con la sesión iniciada, sin escribir la contraseña. Para ver las fotos se sigue pidiendo el código de recuperación.
- La llave que lo permite la guardan los servicios de Google Play, y el servidor solo tiene su parte pública. Abre la sesión, no las fotos: no lleva la clave privada ni el código de recuperación. Deja de valer al cerrar sesión, cambiar la contraseña, suspender o borrar la cuenta, o si pasa un año sin abrir la app.
- Hace falta Android 9 o posterior con servicios de Google Play. En los demás se entra como siempre.
- Servidor: rutas nuevas `/me/restore` y `/auth/restore`, y Node 26 en lugar de 22. Las versiones anteriores de la app siguen funcionando. Sin cambios en el cifrado.
- Política de privacidad (es/en) actualizada.
- Declara Android 17 (`targetSdk` 37), que Google Play exigirá en agosto de 2027.
- En un plegable abierto, una tableta o en apaisado caben más fotos por fila. La bienvenida ya no sale cortada en apaisado.
- Abrir o cerrar un plegable ya no cierra la foto que se está viendo.

## 0.29.0 (versionCode 39)
Estilo más sobrio, con las mismas funciones.
- Sin cajas: listas con líneas finas, avisos en una línea y un solo botón relleno por pantalla. El verde queda para la acción principal y para lo nuevo.
- La cuadrícula de fotos aprovecha mejor el ancho. En el visor, «Denunciar» y «Borrar esta foto» pasan abajo, al alcance del pulgar.
- El campo del código de invitación sale al pulsar «Tengo una invitación». Los enlaces de invitación siguen abriendo la app como antes.
- Dentro de la app, el logotipo es un dibujo de línea. El icono no cambia.
- El botón Atrás cierra el campo del código o el de crear grupo sin salir de la app.
- Sin cambios en el cifrado, el servidor ni los permisos.

## iOS 0.2.0, sin publicar (30/12/2026)
La app de iPhone, al día con Android 0.27.0. No cambia el servidor ni el cifrado.
- Clave del grupo por versiones: funciona en grupos de los que alguien ha salido y abre las fotos anteriores.
- Invitar con enlace, QR y código con la clave dentro, y anular la invitación.
- Términos, denunciar, bloquear, sacar a alguien y salir del grupo.
- Fotos tapadas, visor con zoom, miniaturas, orden por días y subir hasta 20 de una vez.
- Todos los textos en español e inglés, generados desde los de Android.
- La prueba automática recorre la app entera en un iPhone virtual. Sin probar en uno de verdad: cámara, Face ID y capturas de pantalla.
- No tiene los avisos de la 0.28.0 ni entrar con Google o Apple.

## 0.28.0 (versionCode 38)
Avisos sin contenido, y aviso de versión nueva para quien usa el APK.
- Avisos opcionales, apagados de entrada (⋮ > «Avisos»). Cuando alguien sube una foto o entra en un grupo, el móvil dice «Hay novedades» y nada más: ni quién, ni qué, ni en qué grupo.
- No pasan por Google: el móvil pregunta al servidor cada media hora, más o menos. Android lo retrasa si el móvil lleva un rato quieto o ahorra batería.
- La lista de grupos marca con «Novedades» los que tienen algo nuevo desde la última vez que se abrieron.
- El móvil pregunta con una llave que solo sirve para eso y que caduca al mes sin abrir la app. No usa ni renueva la sesión. Deja de valer al desactivar los avisos, cerrar sesión, cambiar la contraseña o borrar la cuenta.
- Quien instaló el APK de GitHub ve al abrir la app que hay una versión nueva, con un botón que lleva a la descarga. Se instala a mano. La versión la dice nuestro servidor: el móvil no habla con GitHub hasta pulsar «Descargar». Con Google Play sigue avisando Play.
- Permisos nuevos: notificaciones (Android lo pregunta al activar los avisos), estado de la red y arranque del móvil.
- Servidor (desplegar antes de publicar la app): `POST /me/news-token`, `GET /news`, `POST /news/off` y `GET /app/latest` (pregunta la versión a GitHub, como mucho cada seis horas); `GET /vaults` añade `latestAt`. Las apps anteriores siguen funcionando.
- Política de privacidad (es/en): qué hacen los avisos.
- iOS: no los tiene.

## 0.27.0 (versionCode 37)
Subir varias fotos de una vez.
- «Galería» deja elegir hasta 20 fotos. Se cifran y se suben de una en una, y arriba se ve por cuál va. «Cancelar» quita las que aún esperan.
- Si se corta la conexión o se llega al límite, las que faltan no se pierden: «Reintentar» sube solo esas. Vale también para una foto recién hecha con la cámara, que antes había que repetir.
- Una foto que no se puede abrir o pesa demasiado se salta y las demás siguen.
- La subida continúa aunque se salga del grupo, y la pantalla no se apaga mientras dura con el grupo abierto.
- Las fotos de cámara que quedaran a medias en el almacenamiento privado de la app se borran al abrirla, pasada una hora.
- Sin cambios en el cifrado ni en las rutas del servidor. La política de privacidad (es/en) habla de varias fotos.

## 0.26.0 (versionCode 36)
Lo nuevo arriba, y una cuadrícula más ligera.
- Las fotos más nuevas salen primero, separadas por días. Cada cuadro dice de quién es la foto y a qué hora llegó, sin destaparla. Las que aún no se han abierto salen en verde y como nuevas.
- En el visor se pasa de una foto a otra deslizando. Cada foto tapada sigue pidiendo su «Ver foto», y hasta entonces no se descarga. Tras «Mostrar todas las fotos» se pasan sin tapar, menos las nuevas.
- Una foto nueva se acepta al pulsar «Ver foto», no al tocar su cuadro.
- Miniaturas: el móvil sube con cada foto una copia pequeña, cifrada con la misma clave, y la cuadrícula solo descarga y abre esa. Las fotos subidas con una versión anterior no la tienen: se descarga la entera y se abre reducida.
- El ojo de arriba destapa o tapa todas las fotos. «Invitar» y «Ajustes» pasan al menú.
- Abrir una foto sin conexión ya no puede cerrar la app: dice que no se pudo cargar.
- Servidor (desplegar antes de publicar la app): `GET /vault` añade `createdAt` y `hasThumb` a cada foto, y `POST` y `GET /vault/items/:id/thumb` guardan y sirven la miniatura. Se borra con la foto. Las apps anteriores siguen funcionando.
- Política de privacidad (es/en): la miniatura, y que el grupo ve quién subió cada foto y cuándo.

## 0.25.0 (versionCode 35)
Empezar un grupo sin esperar a nadie.
- Un grupo recién creado se puede usar con una sola persona. La invitación pasa a ser una tarjeta encima de las fotos.
- Cada persona ve una foto en cuanto la acepta, sin esperar a que la acepten las demás. Quien entra en un grupo tiene que aceptar también las fotos anteriores.
- Invitar con un enlace o un QR, además del código. El enlace abre una página con dos pasos: instalar la app y entrar. La app pregunta antes de unirse.
- «Código de invitación» admite el mensaje entero, el enlace o el código. Si no se puede entrar, lo escrito se queda en el campo. La app dice qué día caduca la invitación; antes decía que valía hasta llenar el grupo.
- El código de recuperación tiene 26 caracteres sin letras que se confundan. Se puede copiar, guardar en el gestor de contraseñas o dejar para mañana. Los códigos anteriores siguen valiendo.
- Servidor (desplegar antes de publicar la app): `status` es el de quien pregunta, `/content` exige haber aceptado la foto (`403 not_accepted_yet`) y `GET /vaults/:id/invite` añade `expiresAt`. Las apps anteriores siguen funcionando.
- La página de invitación está en el repositorio `boveda-web`, en `/i/`, y tiene que estar publicada antes que la app.
- iOS (sin publicar): el mismo formato de código de recuperación.
- Política de privacidad (es/en): cuándo se ve una foto y qué recibe GitHub al abrir una invitación.

## iOS, sin versión publicada (28/12/2026)
- La app iOS se compila y pasa sus pruebas en GitHub Actions (flujo «iOS»), en cada PR que toca `ios/`. No se firma ni se publica.
- Los textos de permiso de cámara y de Face ID están en `ios/project.yml`. El de cámara se perdía al generar el proyecto con XcodeGen y el de Face ID faltaba.

## 0.24.0 (versionCode 34)
Las fotos salen tapadas.
- Al abrir un grupo no se ve ninguna foto. Para ver una hay que tocarla y pulsar «Ver foto». Para verlas todas, «Mostrar» y confirmar.
- Se vuelven a tapar al volver a la lista de grupos o cuando la app se bloquea. Una foto tapada no se descarga ni se descifra.
- Se tapan todas porque, con cifrado de extremo a extremo, ni la app ni el servidor saben qué muestra cada una. Google Play pide que el contenido sexual que puedan subir los usuarios esté oculto por defecto.
- No cambia el cifrado ni el servidor.

## Backend, sin versión de app (26/12/2026)
- Registro: si un correo se registra dos veces con contraseñas distintas antes de verificarlo, el registro pendiente se sigue anulando 15 minutos, pero la explicación llega por correo (español o inglés) y `/auth/register` responde como siempre. Desaparece `409 registration_conflict`. Las apps publicadas pasan a la pantalla del código en lugar de enseñar un error genérico.
- «Reenviar código» repite ese aviso, o el de cuenta existente, cuando no hay código que mandar.
- Express 5.3 y nodemailer 10.6.8.

## Textos legales y ficha de Play, sin versión de app (26/12/2026)
- Política de privacidad (es/en): explica que la app guarda cualquier foto privada y que algunas pueden revelar datos de categoría especial (salud, creencias, vida sexual). Añade el nombre visible, los códigos por correo y el selector de galería. Corrige qué significa confirmar una foto y aclara que la edad la declara cada persona.
- Política de cookies (es/en): la contraseña no recupera las claves; solo el código de recuperación.
- Ficha de Play (es/en): «código de recuperación», cómo se comprueba la edad, y denunciar y bloquear.
- `PRIVACY_POLICY.html`, una copia de julio que ya no era cierta, ahora solo enlaza a la política vigente.

## 0.23.0 (versionCode 33)
Términos de uso, denunciar y bloquear.
- La app pide aceptar los términos de uso antes de llegar a los grupos: al entrar por primera vez, a quien ya tenía cuenta y cada vez que cambian. Están en `/terminos` y `/terms`.
- Denunciar una foto (desde la foto) o a una persona (Ajustes del grupo, Integrantes). El grupo no se entera y la foto no se envía.
- Bloquear a una persona: sale de todos los grupos compartidos, las fotos que subió se borran y no se puede volver a coincidir con ella en ningún grupo. En el menú de grupos, «Personas bloqueadas» permite quitar el bloqueo.
- La bienvenida habla de fotos privadas y de grupos, como la ficha de Play. Antes decía «íntimas» y «los dos», y un grupo admite hasta 5 personas.
- Necesita el servidor con estas rutas: `POST /me/terms`, `POST /vaults/:id/report`, `POST /vaults/:id/members/:userId/block`, `GET` y `DELETE /me/blocks`. Las apps anteriores siguen funcionando.
- Backend: las denuncias llegan por correo a `REPORT_EMAIL` (o a `SMTP_USER`) y se atienden con `src/moderate.js`, que también suspende cuentas. Se borran al año.

## 0.22.0 (versionCode 32)
Las fotos de quien sale del grupo, el código de recuperación y el bloqueo.
- Al sacar a alguien, las fotos que subió se borran para todos. Antes se quedaban en el grupo y esa persona ya no podía borrarlas.
- «Salir del grupo» pregunta qué hacer con tus fotos: borrarlas (marcado) o dejarlas.
- Eliminar la cuenta borra también las fotos que subiste a tus grupos.
- Backend: `POST /vaults/:id/leave` acepta `deletePhotos`. Sin él las fotos se conservan, así que las apps 0.21.0 y anteriores siguen haciendo lo que avisan al salir. Sacar a alguien borra sus fotos desde cualquier versión de la app en cuanto se despliegue el servidor.
- El código de recuperación ya no se pierde si se gira el teléfono o se cierra la app antes de guardarlo: se vuelve a enseñar hasta marcar «Lo guardé en un lugar seguro».
- El menú de grupos permite crear un código de recuperación nuevo; el anterior deja de valer. En «Recupera el acceso», quien no tenga el código puede eliminar la cuenta y empezar de cero.
- La app vuelve a pedir la huella tras 30 segundos en segundo plano (5 minutos si se está haciendo o eligiendo una foto).
- Un corte o un error del servidor ya no cierra la sesión, no vacía la lista de grupos y no puede sustituir la copia de la clave. Si la sesión sí se cerró (por ejemplo, por un cambio de contraseña), la app lo dice y vuelve a la entrada.
- Si falla el borrado de una foto o de la cuenta, la app lo dice en lugar de darlo por hecho.
- El código de recuperación se crea (o se pide, en un móvil nuevo) nada más entrar. Antes, al cambiar de pantalla se cancelaba y no pasaba hasta volver a abrir la app. Si falla, se reintenta solo.
- Al crear un grupo con la sesión ya iniciada, la clave se guarda siempre en el servidor. Si no se puede, el grupo no se crea. Si a alguien le falta su copia de la clave y la tiene en memoria, la app la sube.
- Si una foto no se sube, la app dice por qué.
- El grupo ve un aviso cuando entra alguien (necesita el servidor del 23/12 o posterior).

## Backend, sin versión de app (23/12/2026, segunda parte)
- Página para borrar la cuenta sin tener la app: `/borrar-cuenta` y `/delete-account`. Manda un código al correo de la cuenta (`POST /auth/delete-request`) y con él la borra (`POST /auth/delete-confirm`).
- Los correos no distinguen mayúsculas de minúsculas. Las cuentas antiguas siguen entrando.
- Registrarse o verificar responde igual haya cuenta o no; si ya la hay, se avisa a su dueño por correo.
- Los correos dicen para qué es el código: verificar, cambiar la contraseña o borrar la cuenta.
- `GET /vault` devuelve en `joins` quién entró al grupo en los últimos 7 días. Al borrar una cuenta, su nombre desaparece de los avisos.
- La imagen de Docker instala las versiones exactas de `package-lock.json`.
- `/health` dice si la última copia tiene menos de 36 horas. Un flujo de GitHub lo mira cada media hora y abre una incidencia si el servidor no responde o la copia se atrasa.
- Las pruebas del backend se ejecutan en GitHub en cada PR, y Dependabot vigila las dependencias.

## Backend, sin versión de app (23/12/2026)
- Borrado diferido (una foto, todas o el grupo): repetir la petición ya no cambia quién la hizo ni alarga el plazo. Si lo piden dos personas, nadie puede cancelarlo.
- Los grupos con el borrado vencido se eliminan a su hora aunque nadie vuelva a abrir la app, igual que las fotos.
- Cambiar la contraseña con el código del correo cierra las sesiones abiertas en todos los móviles.
- Pruebas nuevas en `backend/test/borrado.mjs`.

## iOS, sin versión publicada (20/12/2026)
- La app iOS ya no da la clave del grupo sola a quien entra sin ella. Igual que en Android y en el cliente web, aparece «X espera la clave del grupo» con «Dar acceso», y alguien del grupo lo aprueba a mano. Los textos nuevos salen en español o en inglés según el idioma del teléfono.
- Al dar acceso manda la versión de la clave (`keyVersion`) si la conoce.

## Copias y privacidad (20/12/2026)
- `backend/deploy/backup.sh` termina con error si falta la clave pública age, en vez de guardar la copia en claro (solo para pruebas: `BACKUP_ALLOW_PLAINTEXT=1`).
- Política de privacidad (es/en): las copias van cifradas, duran 14 días en el servidor y hasta 61 en la copia externa (protegida contra el borrado los primeros 30), y lo borrado puede seguir en ellas, cifrado, durante ese tiempo. Se añade el proveedor de almacenamiento de copias. `docs/E2EE-SPEC.md` y `docs/estado.md` lo explican igual.
- Cliente web de pruebas (`backend/public/index.html`, no se sirve en producción): el nombre del grupo, los correos, los mensajes de error y los ids se escapan antes de pintarlos.

## Backend, sin versión de app (20/12/2026)
- Registro: si un correo tiene un registro pendiente sin verificar, solo se pueden cambiar sus datos con la misma contraseña. Con otra, el registro pendiente se anula y el correo queda bloqueado 15 minutos (`409 registration_conflict`, con aviso en español o inglés). Las apps actuales lo muestran como error genérico al crear la cuenta.
- Entrar con Google o Apple sobre un registro pendiente lo marca como verificado y descarta su contraseña, su clave pública y su nombre.
- Los campos de texto del cuerpo JSON que llegan con otro tipo se rechazan con `400 invalid_field`. Los errores inesperados responden `500` en JSON y ya no pueden tirar el proceso.

## 0.21.0 (versionCode 31)
Anular invitaciones y sacar a alguien del grupo.
- `values-en/strings.xml` explícito (copia de `values/`): Play Console rechazó el bundle 30 con «No se ha podido traducir a estos idiomas: en» porque intentaba traducir la app al inglés. Al final el 30 se publicó en Alpha el 16/12 y el 31, con este archivo, lo sustituyó el 20/12.
- «Invitar» tiene «Anular este código»: el código deja de valer al momento y sale uno nuevo. Antes solo caducaba a los 7 días.
- En los ajustes del grupo aparecen los integrantes con «Sacar», y «Salir del grupo». Cualquiera del grupo puede sacar a otro; todo el grupo ve «X sacó a Y del grupo» o «Y salió del grupo» durante 24 horas.
- Al salir alguien, el grupo cambia de clave (DEK versión nueva) antes de aceptar fotos nuevas: quien se fue no puede abrir nada de lo que se suba después, ni aunque consiga los archivos cifrados. Las fotos anteriores se siguen viendo gracias a una cadena de claves (la anterior va cifrada con la nueva). Lo que esa persona ya vio o guardó no se puede revocar.
- Backend: `DELETE /vaults/:id/invite`, `POST /vaults/:id/members/:userId/remove`, `POST /vaults/:id/leave`, `POST /vault/rotate`, `GET /vault/key/chain`; columnas `vaults.key_version`, `vaults.rekey_needed`, `vaults.created_by`, `items.key_version`; tablas `vault_key_chain` y `vault_events`. Borrar la cuenta cuenta como salir de cada grupo. Las subidas, «Dar acceso» y la clave del código llevan la versión de la clave (`X-Key-Version` / `keyVersion`); sin ella solo se aceptan en grupos que nunca rotaron, así que las apps 0.20.x siguen funcionando hasta que alguien salga de su grupo. Ver `docs/E2EE-SPEC.md`.
- El workflow de Android pasa también las pruebas unitarias.
- La app Android, la de iOS y el cliente web de pruebas ya no leen ni enseñan el código de verificación o de recuperación que antes podía venir en la respuesta (`devCode`). El código solo llega por correo (issue #5).
- El servidor deja de devolver `devCode` en cualquier entorno, también en desarrollo y en los tests: sin SMTP el código solo se imprime en la consola del servidor. Los tests lo leen de la base de datos.

## Backend, sin versión de app (14/12/2026)
- En producción el código de verificación y de recuperación ya no vuelve en la respuesta HTTP aunque falle el correo, y el servidor no arranca sin `SMTP_HOST` (issue #5).
- Inicio de sesión con Google o Apple: si el proveedor no marca el email como verificado, no se entra ni se crea cuenta.

## 0.20.1 (versionCode 29)
- El .aab lleva los símbolos de las librerías nativas (`debugSymbolLevel = SYMBOL_TABLE`) para que Play Console pueda leer los fallos nativos. La 28 ya se subió a Alpha sin ellos.

## 0.20.0 (versionCode 28)
- Release con R8 (código reducido y ofuscado), como pide Play Console. Reglas de keep para el inicio de sesión con Google y BouncyCastle en `android/app/proguard-rules.pro`.
- Sin copia de seguridad de Android ni transferencia a otro móvil (`allowBackup=false` y reglas de extracción): la cuenta se recupera con la frase.

## 0.19.0 (versionCode 27)
Seguridad del cifrado: que ni quien controle el servidor pueda llegar a las fotos.
- La app ya no da la clave del grupo sola a quien entra sin ella: aparece «X espera la clave del grupo» con el botón «Dar acceso», y alguien del grupo lo aprueba a mano. Quien se une con el código largo de 24 caracteres sigue entrando al instante.
- La clave privada ya no se guarda en el servidor envuelta con la contraseña. En un móvil nuevo se recupera solo con la frase de recuperación; la contraseña sirve para entrar, no para abrir nada.
- Backend: el servidor ignora y borra la clave envuelta con contraseña (migración al arrancar) y el login ya no la devuelve; nadie puede pisar la clave de otro integrante (`409 key_exists`); los códigos de invitación caducan a los 7 días (`INVITE_TTL_DAYS`) y unirse tiene límite de intentos por IP y por usuario (`RL_PAIR_PER_15MIN`).
- Cliente web: los mismos cambios (aprobar a mano y recuperación solo por frase).

## 0.18.0 (versionCode 26)
- Icono nuevo: bóveda neón violeta y rosa con un corazón en el dial.

## 0.17.3 (versionCode 24)
- Pantallas rediseñadas y traducidas al español y al inglés: verificar el correo, contraseña nueva, desbloqueo, fecha de nacimiento tras entrar con Google, código de recuperación, invitar, vista del grupo, visor de foto, ajustes y cuenta atrás del borrado (PR #25).
- Arreglos: el desbloqueo decía «Unlock Couples App»; los errores del código de recuperación no se mostraban; desde «Recupera el acceso» ya se puede cerrar sesión; los textos del borrado del grupo ya no dicen «both» en grupos de hasta 5.
- Sin cambios del servidor ni del cifrado.

## 0.17.2 (versionCode 23)
- Icono nuevo: puerta de bóveda con un corazón-cerradura, el mismo de la ficha de Google Play (incluye versión monocroma para iconos temáticos).
- Sin cambios de comportamiento ni del servidor.

## 0.17.0 (versionCode 21)
- La invitación lleva la clave del grupo: quien se une la recibe al instante, sin que nadie más abra la app. Código largo (24 caracteres); los códigos de 8 siguen valiendo.
- Aviso dentro de la app cuando hay una versión nueva en Google Play (actualización flexible).
- Backend: `POST /vaults/:id/invite/key` y `GET /pair/invite-key/:code` (columna `invites.wrapped_key`); compatible con apps viejas.

## 0.16.0 (versionCode 20)
- Rediseño de UI/UX: tema oscuro con acento menta, tarjetas de grupo, pantalla de espera de clave, hoja inferior para invitar, cuadrícula de fotos limpia, una sola franja de estado, acciones destructivas separadas en Ajustes.

## 0.15.2 (versionCode 19) - 2026-10-14
- Quien entra a un grupo ya no se queda con una rueda infinita: la app muestra "Waiting for a group member to share the key" y desactiva las subidas hasta que llegue la clave.
- La clave del grupo se reparte desde cualquier pantalla (lista de grupos incluida), no solo con el grupo abierto, cada 10 s como maximo.

## [0.15.1] — 2026-10-14 (versionCode 18)

### Corregido
- Botón Invite: fallaba en silencio (grupo lleno, sesión caducada o sin red). Ahora explica el motivo, muestra el código grande y permite copiarlo o compartirlo.

## [0.15.0] — 2026-10-14 (versionCode 17, incluye lo de 0.14.0)

### Añadido
- La fecha de nacimiento se elige en un calendario (no se puede elegir una fecha futura).
- Autofill: email y contraseña usan el gestor de contraseñas del sistema (sugiere contraseña nueva al registrarse y ofrece guardarla). Compose BOM 2024.09.00 -> 2025.06.00 (necesario para la API pública de autofill).
- Foto a pantalla completa con zoom (pellizco, arrastre, doble toque); ventana con FLAG_SECURE propio.

## [0.14.0] — 2026-10-14 (versionCode 16, no se publicó por separado)

### Añadido
- Nombre visible: se pide un nombre al crear la cuenta, el grupo muestra quién está ("Ana (you), Beto"), y se puede cambiar en Settings. Cuentas sin nombre muestran "Member N" y un aviso para ponerlo. Backend: columna `users.display_name`, `POST /me/name`, `memberNames`/`myName` en `GET /vault` (compatible con apps viejas). Desplegado en la VM de Oracle el 2026-10-14.
- La pantalla de inicio dice "Boveda" en vez de "Couples App".

## [0.13.0] — 2026-10-14 (versionCode 15, publicada en Alpha; targetSdk 36)

Feedback de un tester en prueba cerrada.

### Corregido
- Nombre del icono instalado ("Couples App") ahora es "Boveda" y el icono adaptativo es el mismo de la ficha de Play.
- Borrar una foto ahora muestra un aviso y una cuenta atrás con botón "Undo"; el refresco es cada 3 s.
- "Delete all photos" ya no destruye el grupo (usa `/vault/clear`); la acción de destruir el grupo es aparte ("Delete group").
- La foto pendiente de confirmar muestra "Tap to view" (tocar confirma y abre) en lugar de "Confirm to share".
- El interruptor de gracia se llama "Undo period (60s)", explica qué hace y ahora se guarda (antes se reseteaba al reabrir el diálogo).

## [0.11.0] — 2026-06-25

### Corregido
- **Android — login con Google que "volvía al login sin pasar nada".** Para una cuenta nueva
  en el backend, `/auth/sso` pide la fecha de nacimiento antes de crear la cuenta, momento en
  que el usuario todavía no está logueado. El ruteo de pantallas evaluaba `!loggedIn ->
  OnboardingScreen` **antes** que `ssoNeedsBirthdate -> SsoBirthdateScreen`, dejando la pantalla
  de fecha de nacimiento inalcanzable: al elegir la cuenta de Google, la app volvía al login sin
  error. Se reordenó el `when` para evaluar `ssoNeedsBirthdate` antes del Onboarding.
  - Síntoma reportado: "presiono Continuar con Google, selecciono mi usuario y vuelve a la
    pantalla anterior, como si no pasara nada".
  - Funcionaba "antes" porque la cuenta ya existía en el backend usado (SSO devolvía "ok"
    directo); contra producción la cuenta no existía y caía en el camino roto.

## [0.10.0] — 2026-06-25

### Mejorado
- **Android — visor de fotos más robusto.** Se reescribió `ViewerDialog` (cambios hechos
  desde Android Studio) para manejar estados explícitos: muestra un indicador "Descifrando…"
  mientras carga, un mensaje de error claro si no se puede obtener el contenido o falta la
  clave del grupo, y la imagen descifrada cuando está lista. Misma base que el fix de 0.9.0
  (descifrado en memoria + caché), con mejor feedback al usuario.

## [0.9.0] — 2026-06-25

### Corregido
- **Android — las fotos ahora se muestran.** La app descifraba el contenido pero nunca lo
  dibujaba: la grilla mostraba solo un emoji y el visor descartaba los bytes descifrados
  (texto "contenido descifrado en memoria"). Esto hacía que pareciera que no se podían ver
  las fotos —ni las subidas desde la webapp ni las propias—, y que subir/tomar no funcionaba.
  - `ViewerDialog` ahora renderiza la imagen descifrada (`Image` + `asImageBitmap`).
  - `Tile` muestra la miniatura real de las fotos compartidas; las pendientes mantienen el
    estado de confirmación.
  - Nuevo composable reutilizable `DecryptedPhoto` (descifra en corrutina, spinner mientras carga).
  - Caché en memoria de fotos descifradas en `AppState` (solo RAM, se limpia al cambiar de
    grupo o cerrar sesión) para evitar re-descargar y re-descifrar al hacer scroll.

### Verificado (sin cambios necesarios)
- El formato de cifrado de fotos de Android (`iv|tag|ct`, AES-256-GCM) es idéntico al de la
  webapp: la interoperabilidad cripto es correcta, las fotos de la webapp se descifran bien.
- Captura de cámara (`FileProvider` + `file_paths.xml` cubriendo `cache/camera/`) y config de
  red están correctas.

### Nota
- Recordá que una foto solo pasa a "compartida" (y por lo tanto visible) cuando **todos** los
  integrantes la confirman; con un solo integrante queda en estado pendiente por diseño.

## [0.8.0] — 2026-06-25

### Cambiado
- **iOS:** se unificó el texto de confirmación de "Eliminar mi cuenta". La alerta ahora
  usa el mismo mensaje que el footer del botón y que Android: *"Esto borra tu cuenta de
  forma permanente. Si quedás como único integrante de un grupo, ese grupo y sus fotos se
  borran también. No se puede deshacer."* Antes la alerta decía un texto más amplio que
  podía sugerir un borrado mayor al real.
- Bump de versión Android a `0.8.0` (versionCode 8).

### Notas
- No hay cambios funcionales en el cliente Android respecto a 0.7.0 (su texto ya era el
  correcto); el APK de esta versión sólo difiere en el número de versión.
- La corrección de iOS está en el código (`ios/AppParejas/Views.swift`) y se reflejará al
  compilar con Xcode.

## Versiones anteriores

Releases previas (APK en la raíz del repo), sin notas detalladas registradas en su momento:

- **0.7.0** — 2026-06-25
- **0.6.0** — 2026-06-24
- **0.5.0** — 2026-06-24
- **0.4.0** — 2026-06-24
- **0.3.0** — 2026-06-24
- **0.2.0** — 2026-06-23
