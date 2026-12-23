# Atender denuncias

La app deja denunciar una foto o a una persona. El servidor guarda la denuncia y manda un correo a `REPORT_EMAIL`
(si no está definido, a `SMTP_USER`). El correo lleva identificadores, no los correos de nadie. Nunca llega la foto:
está cifrada y el servidor no puede abrirla.

En el servidor, desde la carpeta del `docker-compose.yml`:

```
sudo docker compose exec backend node --experimental-sqlite src/moderate.js list
sudo docker compose exec backend node --experimental-sqlite src/moderate.js suspend <cuenta>
sudo docker compose exec backend node --experimental-sqlite src/moderate.js close <denuncia>
```

- `suspend` cierra las sesiones de la cuenta y no la deja volver a entrar. No borra nada. `unsuspend` lo deshace.
- `close` quita la denuncia de la lista. Todas se borran al año.
- Google pide actuar «a tiempo», sin dar un plazo: conviene mirar cada denuncia el mismo día.
- Si alguien manda la imagen de un menor, no se abre, no se copia y no se reenvía: se avisa a la policía.
