# Subir versiones a Google Play desde GitHub

El flujo «Subir a Google Play (borrador)» toma un `.aab` compilado en `main` y lo deja como borrador
en la prueba cerrada Alpha. Enviarlo a revisión y publicarlo sigue haciéndose en Play Console.

Ojo: si en «Resumen de publicación» hay otros cambios guardados sin enviar (por ejemplo, Seguridad
de los datos), el flujo puede mandarlos a revisión al guardar el borrador. Pasó en la 0.23.0.
Míralo antes de lanzarlo.

No hay ninguna clave guardada: Google se fía de la identidad que GitHub da a este repositorio
(Workload Identity Federation) y entrega un permiso de 15 minutos.

## Qué hay que crear una vez
1. En Google Cloud, un proyecto con dos API activadas: «Google Play Android Developer API» e
   «IAM Service Account Credentials API».
2. Una cuenta de servicio sin ningún rol en el proyecto y sin claves.
3. Un grupo de identidades con un proveedor OIDC, emisor `https://token.actions.githubusercontent.com`:
   - Asignaciones: `google.subject=assertion.sub` y `attribute.repository_id=assertion.repository_id`
   - Condición: `assertion.repository_id == 'ID_DEL_REPO' && assertion.ref == 'refs/heads/main' && assertion.workflow_ref.contains('/.github/workflows/play-subir.yml@')`
4. En la cuenta de servicio, el rol «Usuario de Workload Identity» solo para
   `principalSet://…/attribute.repository_id/ID_DEL_REPO`.
5. En Play Console, Usuarios y permisos: invitar a la cuenta de servicio solo para esta app, con
   «Lanzar aplicaciones en canales de prueba». Sin producción, finanzas ni datos de usuarios.
6. En GitHub, las variables `PLAY_WIF_PROVIDER` y `PLAY_SERVICE_ACCOUNT`.

## Cada versión
1. Actualizar `docs/play-store/novedades/es-ES.txt` y `en-GB.txt` (500 caracteres como máximo cada uno).
   Los nombres son los idiomas de la ficha de Play; con otro código, Play no muestra las notas.
2. Lanzar el flujo con el número de la compilación de `main`.
3. Revisar el borrador en Play Console y enviarlo.

Para cortar el acceso: quitar la cuenta de servicio de Usuarios y permisos en Play Console.
