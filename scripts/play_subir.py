#!/usr/bin/env python3
"""Sube un .aab a Google Play y lo deja como BORRADOR en un canal de pruebas.

No envía nada a revisión ni publica: eso se hace a mano en Play Console.
Uso: PLAY_TOKEN=... play_subir.py app.aab canal carpeta_novedades nombre_version
"""
import json
import os
import pathlib
import sys
import urllib.error
import urllib.request

APP = "com.boveda.app.apk"
API = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{APP}/edits"
SUBIDA = f"https://androidpublisher.googleapis.com/upload/androidpublisher/v3/applications/{APP}/edits"
MAX_NOVEDADES = 500  # límite de Play por idioma


def leer_novedades(carpeta):
    notas = []
    for f in sorted(pathlib.Path(carpeta).glob("*.txt")):
        texto = f.read_text(encoding="utf-8").strip()
        if not texto or len(texto) > MAX_NOVEDADES:
            raise SystemExit(f"{f}: {len(texto)} caracteres; debe tener entre 1 y {MAX_NOVEDADES}")
        notas.append({"language": f.stem, "text": texto})
    if not notas:
        raise SystemExit(f"No hay novedades en {carpeta}")
    return notas


def con_borrador(actuales, codigo, nombre, notas):
    """Conserva lo que ya sirve el canal y cambia solo el borrador."""
    quedan = [r for r in actuales if r.get("versionCodes") and r.get("status") != "draft"]
    if any(str(codigo) in r["versionCodes"] for r in quedan):
        raise SystemExit(f"La versión {codigo} ya está en el canal")
    return quedan + [{"name": nombre, "versionCodes": [str(codigo)], "status": "draft", "releaseNotes": notas}]


def pedir(metodo, url, cuerpo=None, tipo="application/json"):
    datos = json.dumps(cuerpo).encode() if isinstance(cuerpo, dict) else cuerpo
    req = urllib.request.Request(url, data=datos, method=metodo, headers={
        "Authorization": f"Bearer {os.environ['PLAY_TOKEN']}", "Content-Type": tipo})
    try:
        with urllib.request.urlopen(req, timeout=300) as r:
            return json.loads(r.read() or b"{}")
    except urllib.error.HTTPError as e:
        raise SystemExit(f"Play respondió {e.code} a {metodo}: {e.read().decode(errors='replace')}")


def main(aab, canal, carpeta, nombre):
    if canal == "production" or canal.endswith(":production"):
        raise SystemExit("Este script no toca producción")
    notas = leer_novedades(carpeta)
    edicion = pedir("POST", API, {})["id"]
    paquete = pedir("POST", f"{SUBIDA}/{edicion}/bundles?uploadType=media",
                    pathlib.Path(aab).read_bytes(), "application/octet-stream")
    codigo = paquete["versionCode"]
    print(f"Subido: versión {codigo}, sha256 {paquete.get('sha256')}")
    pista = f"{API}/{edicion}/tracks/{canal}"
    actuales = pedir("GET", pista).get("releases", [])
    pedir("PUT", pista, {"track": canal,
                         "releases": con_borrador(actuales, codigo, f"{codigo} ({nombre})", notas)})
    # Si hay algo en revisión, falla en vez de cancelarlo.
    pedir("POST", f"{API}/{edicion}:commit?changesInReviewBehavior=ERROR_IF_IN_REVIEW")
    print(f"Borrador {codigo} ({nombre}) guardado en «{canal}». Falta revisarlo y enviarlo en Play Console.")


if __name__ == "__main__":
    if len(sys.argv) != 5:
        raise SystemExit(__doc__)
    main(*sys.argv[1:])
