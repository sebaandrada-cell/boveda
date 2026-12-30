"""Recorre la app en el emulador y guarda capturas de pantalla reales. Uso: capturas.py SALIDA"""
import json, os, re, subprocess, sys, time, urllib.parse, urllib.request
import xml.etree.ElementTree as ET

OUT, PKG, MAIL = sys.argv[1], "com.boveda.app.apk", "marta@example.com"
os.makedirs(OUT, exist_ok=True)

def adb(*a, **k): return subprocess.run(["adb", *a], check=k.get("check", True), capture_output=True, timeout=90).stdout
def sh(c, **k): return adb("shell", c, **k).decode(errors="replace")
def ctl(accion, **p):
    return json.load(urllib.request.urlopen(f"http://127.0.0.1:3001/{accion}?" + urllib.parse.urlencode(p), timeout=120))

def nodos():
    for _ in range(8):
        sh("uiautomator dump /sdcard/u.xml", check=False)
        try: return [n.attrib for n in ET.fromstring(adb("exec-out", "cat", "/sdcard/u.xml")).iter("node")]
        except ET.ParseError: time.sleep(1)
    raise SystemExit("no hay volcado de pantalla")

def busca(t, espera=30, exacto=True):
    fin = time.time() + espera
    while True:
        ns = nodos()
        for n in ns:
            v = (n.get("text") or "", n.get("content-desc") or "")
            if any(x == t if exacto else t in x for x in v): return n
        if time.time() > fin:
            foto("error"); print([n["text"] for n in ns if n.get("text")]); raise SystemExit(f"no aparece: {t}")
        time.sleep(1)

def toca(t, **k):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", busca(t, **k)["bounds"]))
    sh(f"input tap {(x1+x2)//2} {(y1+y2)//2}"); time.sleep(1.2)

def escribe(campo, texto):
    toca(campo); sh("input text '" + texto.replace(" ", "%s") + "'"); time.sleep(.5)
    if "mInputShown=true" in sh("dumpsys input_method"): sh("input keyevent 4"); time.sleep(.8)

def foto(nombre):
    time.sleep(1.5)
    with open(f"{OUT}/{nombre}.png", "wb") as f: f.write(adb("exec-out", "screencap", "-p"))
    print("captura", nombre, flush=True)

def demo(cmd): sh("am broadcast -a com.android.systemui.demo -e command " + cmd)

for s in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"): sh(f"settings put global {s} 0")
sh("settings put global hide_error_dialogs 1"); sh("settings put system time_12_24 24")
sh("settings put global sysui_demo_allowed 1"); sh("settings put secure autofill_service null")
sh(f"cmd locale set-app-locales {PKG} --user 0 --locales es-ES")
sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1"); time.sleep(5)
demo("enter"); demo("clock -e hhmm 2145"); demo("battery -e level 80 -e plugged false")
demo("network -e wifi show -e level 4 -e fully true"); demo("network -e mobile hide"); demo("notifications -e visible false")

busca("Crear cuenta con correo", espera=90); foto("01-bienvenida")
toca("Crear cuenta con correo")
escribe("Tu nombre", "Marta"); escribe("Correo", MAIL); escribe("Contraseña", "ejemplo-1234")
# el campo de la fecha queda tapado por su capa pulsable: se toca justo encima del texto de ayuda
y = int(re.findall(r"\d+", busca("Solo para mayores de 18 años.")["bounds"])[1])
sh(f"input tap 400 {y-110}"); time.sleep(1.5)
toca("15", exacto=False); toca("Aceptar")
toca("Crear cuenta"); busca("Verifica tu correo")
escribe("Código", ctl("codigo", email=MAIL)["codigo"]); toca("Verificar")
busca("Acepto"); foto("02-terminos"); toca("Acepto")
busca("Guarda tu código de recuperación")          # sin captura: es una clave, aunque sea de ejemplo
n = busca("Lo guardé en un lugar seguro"); y = [int(v) for v in re.findall(r"\d+", n["bounds"])]
sh(f"input tap {y[0]-50} {(y[1]+y[3])//2}"); toca("Continuar")
toca("Nuevo grupo"); escribe("Nombre del grupo (pareja, familia, equipo…)", "Escapadas"); toca("Crear grupo")
busca("Esperando a que alguien se una…"); foto("03-invitar")
codigo = next(re.sub(r"\s|-", "", n["text"]) for n in nodos() if re.fullmatch(r"[0-9A-Z]{24}", re.sub(r"\s|-", "", n.get("text") or "")))
ctl("grupo", codigo=codigo, email=MAIL)
busca("Anular este código"); time.sleep(6); foto("04-anular")   # la hoja del código sigue abierta al entrar la gente
sh("input keyevent 4"); time.sleep(1); busca("Hacer foto"); foto("04-grupo")
ctl("espera"); busca("Dar acceso"); foto("05-dar-acceso")
toca("Dar acceso"); time.sleep(3)

def escena(f):
    """Una escena que falla no estropea las demás: vuelve al grupo y sigue."""
    try: f()
    except SystemExit as e:
        print(e, flush=True); os.replace(f"{OUT}/error.png", f"{OUT}/error-{f.__name__}.png")
        for _ in range(4):
            if any(n.get("text") == "Hacer foto" for n in nodos()): break
            sh("input keyevent 4"); time.sleep(1.5)

def denunciar():
    toca("Foto compartida"); busca("Denunciar"); time.sleep(2); foto("06-foto")
    toca("Denunciar"); busca("Denunciar esta foto"); foto("07-denunciar"); toca("Cancelar"); toca("Cerrar")
def ajustes():
    toca("Ajustes"); busca("Integrantes"); foto("08-ajustes")
    sh("input swipe 540 1700 540 700 400"); time.sleep(1); foto("09-integrantes")
def bloquear(): toca("Bloquear"); busca("Bloquear a", exacto=False); foto("10-bloquear"); toca("Cancelar")
def salir():
    sh("input swipe 540 1900 540 700 400"); toca("Salir del grupo"); busca("¿Salir de este grupo?"); foto("11-salir"); toca("Cancelar")
for f in (denunciar, ajustes, bloquear, salir): escena(f)
