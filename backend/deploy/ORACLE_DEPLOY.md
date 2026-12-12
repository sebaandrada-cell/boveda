# Desplegar el backend en Oracle Cloud (Always Free) — runbook

Objetivo: dejar `https://parejas.duckdns.org` corriendo 24/7 gratis en una VM de Oracle.
Esto arregla la URL de privacidad **y** hace que la app funcione para testers y para la revisión de Google.

Mismo dominio de siempre (`parejas.duckdns.org`), así **no** hay que tocar la app ni la ficha de Play.

---

## Parte A — Cuenta (SOLO VOS; no lo puedo hacer yo)

1. Entrá a https://www.oracle.com/cloud/free/ y creá la cuenta.
2. Verificá con tarjeta (no cobra: la VM que usamos es "Always Free"). Elegí una **Home Region** cercana (ej. Brazil East / São Paulo).

> Avisame cuando la cuenta esté lista y yo sigo desde acá manejando la consola web.

## Parte B — Crear la VM (te la manejo yo por el navegador, o seguí estos pasos)

1. Consola OCI → **Compute → Instances → Create instance**.
2. **Image & shape**: Ubuntu 22.04. Shape **Always Free**:
   - `VM.Standard.A1.Flex` (ARM, 1 OCPU / 6 GB) — recomendada, o
   - `VM.Standard.E2.1.Micro` (AMD) si no hay ARM disponible.
3. **SSH keys**: "Generate a key pair for me" → **descargá la private key** (la vas a necesitar para entrar).
4. Create. Anotá la **IP pública** de la instancia.

## Parte C — Abrir puertos 80 y 443 en OCI

Consola OCI → **Networking → Virtual Cloud Networks → (tu VCN) → Security Lists → Default Security List → Add Ingress Rules**:

| Source CIDR | IP Protocol | Destination Port |
|-------------|-------------|------------------|
| 0.0.0.0/0   | TCP         | 80               |
| 0.0.0.0/0   | TCP         | 443              |

(El puerto 22 ya viene abierto para SSH.)

## Parte D — Apuntar DuckDNS a la VM

Desde la VM (una vez adentro por SSH), o desde cualquier lado con la IP:

```bash
curl "https://www.duckdns.org/update?domains=parejas&token=TU_TOKEN_DUCKDNS&ip="
# Debe responder: OK
```

El token está en `backend/deploy/duckdns.env` (no lo pego acá por seguridad).
Con `ip=` vacío, DuckDNS toma la IP desde donde corrés el curl → corrélo **en la VM**.

## Parte E — Subir el backend y desplegar

1. Desde tu **Mac**, copiá la carpeta backend a la VM (usá la private key descargada):

```bash
cd "/Users/sebas/Documents/Claude/Projects/App Parejas"
scp -i /ruta/a/tu-private-key.key -r backend ubuntu@IP_PUBLICA:~/App-Parejas-backend
```

2. Copiá tu `.env` actual (con las MISMAS claves) a la carpeta del compose en la VM:

```bash
scp -i /ruta/a/tu-private-key.key backend/.env ubuntu@IP_PUBLICA:~/App-Parejas-backend/deploy/.env
```

> ⚠️ Las claves `MASTER_KEY` y `JWT_SECRET` **deben ser las mismas** que ya usás. Si cambian,
> los datos cifrados existentes quedan irrecuperables. Por eso copiamos tu `.env` tal cual.

3. Entrá a la VM y corré el script (hace todo: Docker, firewall local, compose):

```bash
ssh -i /ruta/a/tu-private-key.key ubuntu@IP_PUBLICA
cd ~/App-Parejas-backend/deploy
chmod +x deploy-oracle.sh
./deploy-oracle.sh
```

## Parte F — Verificar

Abrí en el navegador (esperá ~1 min a que Caddy emita el certificado):

- https://parejas.duckdns.org/health  → debe responder OK
- https://parejas.duckdns.org/privacidad  → debe mostrar la política

Cuando esto cargue, volvé a Play Console y **enviamos los 15 cambios a revisión**.

---

### Notas
- La VM Always Free no se apaga sola: queda 24/7 sin costo.
- Si más adelante querés migrar/actualizar: `git pull` (o re-`scp`) y `sudo docker compose up -d --build`.
- Backups: los datos viven en el volumen docker `parejas_data` (DB + blobs cifrados). `backup.sh` hace
  una copia diaria desde cron dentro de la VM (instantánea coherente de SQLite con `VACUUM INTO` + fotos
  cifradas) en `~/backups/parejas-AAAA-MM-DD-HHMM.tar.gz` y borra las de más de 14 días. Instalación en
  la cabecera del script. Las copias están en la misma VM: para sobrevivir a la pérdida de la VM hay que
  bajarlas también a otro sitio (por ejemplo con `scp` desde tu ordenador).
- Restaurar una copia: parar el backend, vaciar el volumen, descomprimir la copia en él y renombrar
  `snapshot.db` a `app.db`; después `sudo docker compose up -d`.
