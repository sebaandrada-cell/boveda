# Verificación de email

Al registrarse, el servidor crea la cuenta **sin verificar** y envía un **código de 6 dígitos** al email. Recién al ingresar el código la cuenta se activa y se emiten los tokens. El **login** queda bloqueado hasta verificar.

## Modo prueba (sin configurar email)

Si no configurás SMTP (solo fuera de producción), el código **no se envía por correo**: se imprime en la **consola del servidor** y desde ahí lo copiás. Nunca vuelve en la respuesta HTTP ni se muestra en la app (issue #5). En producción el servidor no arranca sin `SMTP_HOST`.

## Producción: enviar el código por email real

Configurá SMTP por variables de entorno (en `.env` o en los secretos del hosting). Ejemplos:

### Gmail
1. Activá la verificación en 2 pasos en tu cuenta de Google.
2. Creá una **contraseña de aplicación** (App Password) en https://myaccount.google.com/apppasswords
3. Variables:
   ```
   SMTP_HOST=smtp.gmail.com
   SMTP_PORT=587
   SMTP_SECURE=false
   SMTP_USER=tucorreo@gmail.com
   SMTP_PASS=la_app_password_de_16_letras
   SMTP_FROM=Bóveda <tucorreo@gmail.com>
   ```

### Proveedor transaccional (recomendado para volumen): SendGrid, Mailgun, Postmark, AWS SES
Usá el SMTP que te da el proveedor. Ejemplo SendGrid:
```
SMTP_HOST=smtp.sendgrid.net
SMTP_PORT=587
SMTP_USER=apikey
SMTP_PASS=tu_api_key
SMTP_FROM=Bóveda <no-reply@tudominio.com>
```

Reiniciá el backend después de configurar. Con SMTP activo, el código viaja solo por email.

## Endpoints

- `POST /auth/register` → crea la cuenta y envía el código. Si el correo ya tiene cuenta responde lo mismo y el dueño recibe un aviso. Devuelve `{ needsVerification: true, email }`. El código nunca va en la respuesta.
- `POST /auth/verify { email, code }` → activa la cuenta y devuelve los tokens.
- `POST /auth/resend { email }` → reenvía el código.
- `POST /auth/login { email, password }` → bloqueado con `403 email_not_verified` si el email no fue verificado.

## Borrar todos los usuarios (reset)

Para empezar de cero (borra cuentas, grupos y fotos):
```
cd backend
# detené el servidor (Ctrl+C) y:
rm -rf data
./start.sh
```
