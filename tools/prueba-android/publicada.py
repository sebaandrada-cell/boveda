"""La versión publicada, tal cual: tamaño del DEX y arranque sin red. Uso: publicada.py APP.aab [APP.apk SALIDA]"""
import io, json, subprocess, sys, time, zipfile
z = zipfile.ZipFile(sys.argv[1])
if len(sys.argv) == 2:
    dex = [i for i in z.infolist() if i.filename.endswith(".dex")]
    for i in dex: print(i.filename, f"{i.file_size/1e6:.2f} MB sin comprimir, {i.compress_size/1e6:.2f} MB comprimido")
    print(f"DEX total: {sum(i.file_size for i in dex)/1e6:.2f} MB (Play exige optimización por encima de 10 MB)")
    for n in z.namelist():
        if n.endswith("r8.json"):
            d = json.loads(z.read(n)); print(n, json.dumps({k: d.get(k) for k in ("version", "options", "stats", "compilationInfo") if k in d})[:3000])
    print("metadatos:", [n for n in z.namelist() if n.startswith("BUNDLE-METADATA")])
    sys.exit()
from PIL import Image
def sh(c): return subprocess.run(["adb", "shell", c], capture_output=True, timeout=90).stdout.decode()
PKG = "com.boveda.app.apk"
# Sin red: esta copia lleva la dirección del servidor de verdad y aquí no se le habla.
sh("svc wifi disable; svc data disable; cmd connectivity airplane-mode enable"); time.sleep(3)
print("ping sin red:", sh("ping -c1 -W2 8.8.8.8 | tail -2").strip() or "sin salida")
print(sh(f"dumpsys package {PKG} | grep -E 'versionName|versionCode'").strip())
sh("logcat -b all -c"); sh(f"am start -W -n {PKG}/com.appparejas.MainActivity"); time.sleep(12)
sh("uiautomator dump /sdcard/u.xml"); x = sh("cat /sdcard/u.xml")
aviso = any(t in x for t in ("No se pudo conectar", "Couldn", "Could not connect", "connect to the server"))
r = subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True)
try: negro = max(c for p in Image.open(io.BytesIO(r.stdout)).convert("RGB").resize((60, 120)).crop((0, 10, 60, 110)).getdata() for c in p) < 8
except Exception as e: negro = True; print("screencap no da imagen:", (r.stderr.decode() or repr(e))[:200])
caida = PKG in sh("logcat -d -b crash")
print("versión publicada: arranca", not caida and PKG in x, "| avisa de que no hay conexión", aviso, "| captura bloqueada", negro)
sh("cmd connectivity airplane-mode disable; svc wifi enable; svc data enable")
sys.exit(0 if not caida and PKG in x and negro else 1)
