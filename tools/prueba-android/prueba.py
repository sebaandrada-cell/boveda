"""Recorre la app en un emulador contra servidor.mjs y comprueba cada paso. Uso: prueba.py SALIDA [actualizar] (con adb y la app instalada).

Las fotos de prueba son de un solo color: así se puede saber, mirando los píxeles, si una foto se ve o está tapada.
Un paso que falla no corta el resto. Deja SALIDA/resultado.json y una captura por paso."""
import io, json, os, re, subprocess, sys, time, traceback, urllib.error, urllib.parse, urllib.request
import xml.etree.ElementTree as ET
from PIL import Image

OUT, PKG, MAIL = sys.argv[1], "com.boveda.app.apk", "marta@example.com"
MAGENTA, VERDE = (255, 0, 255), (0, 255, 0)      # foto de Lucía, foto de este móvil
CLAVE, CLAVE2 = "ejemplo-1234", "ejemplo-5678"
os.makedirs(OUT, exist_ok=True)
resultados = []

class Fallo(Exception): pass
class SinProbar(Exception): """El emulador no da para probarlo. Se dice, y no cuenta ni como bien ni como fallo."""

def adb(*a, check=True, t=120): return subprocess.run(["adb", *a], check=check, capture_output=True, timeout=t).stdout
def sh(c, **k): return adb("shell", c, check=False, **k).decode(errors="replace").strip()
def ctl(accion, **p):
    try: return json.load(urllib.request.urlopen(f"http://127.0.0.1:3001/{accion}?" + urllib.parse.urlencode(p), timeout=60))
    except urllib.error.HTTPError as e: raise Fallo(f"servidor de pruebas: {e.read().decode()}")
API = int(sh("getprop ro.build.version.sdk"))

def nodos():
    for _ in range(10):
        sh("rm -f /sdcard/u.xml; uiautomator dump /sdcard/u.xml")
        try: return [n.attrib for n in ET.fromstring(adb("exec-out", "cat", "/sdcard/u.xml", check=False)).iter("node")]
        except ET.ParseError: time.sleep(1)
    raise Fallo("no hay volcado de pantalla")
def textos(ns=None): return [v for n in (ns or nodos()) for v in (n.get("text"), n.get("content-desc")) if v]
def caja(n): return list(map(int, re.findall(r"\d+", n["bounds"])))
def hay(t, exacto=True, ns=None): return any(x == t if exacto else t in x for x in textos(ns))
def busca(t, espera=25, exacto=True, n=0):
    fin = time.time() + espera
    while True:
        ns = nodos()
        ok = [x for x in ns if any(v and (v == t if exacto else t in v) for v in (x.get("text"), x.get("content-desc")))]
        if len(ok) > n: return ok[n]
        if time.time() > fin: raise Fallo(f"no aparece «{t}». En pantalla: {textos(ns)}")
        time.sleep(.7)
def pulsa(n):
    x1, y1, x2, y2 = caja(n); sh(f"input tap {(x1+x2)//2} {(y1+y2)//2}"); time.sleep(1.2)
def toca(t, **k): pulsa(busca(t, **k))
def activo(t):
    """Compose pone el estado en el botón, no en su texto: se miran los nodos más pequeños que lo envuelven."""
    a = caja(busca(t)); area = lambda b: (b[2]-b[0]) * (b[3]-b[1])
    c = [n for n in nodos() if (b := caja(n)) and b[0] <= a[0] and b[1] <= a[1] and b[2] >= a[2] and b[3] >= a[3]]
    return all(n["enabled"] == "true" for n in sorted(c, key=lambda n: area(caja(n)))[:3])
def teclado_fuera():
    d = sh("dumpsys input_method")     # si el teclado no se ve de verdad, «atrás» saldría de la pantalla
    if "mInputShown=true" in d and not re.search(r"mImeWindowVis=(0x)?0\b", d): sh("input keyevent 4"); time.sleep(.8)
def teclea(texto): sh("input text '" + texto.replace(" ", "%s") + "'"); time.sleep(.5)
def escribe(campo, texto, **k):
    """Escribe en un campo; si ya tenía algo (la app recuerda el correo al volver atrás), lo quita antes."""
    toca(campo, **k); sh("input keyevent " + " ".join(["67"]*30 + ["112"]*30)); teclea(texto); teclado_fuera()
def reescribe(texto_actual_o_campo, texto):
    toca(texto_actual_o_campo); sh("input keyevent 123"); sh("input keyevent " + " ".join(["67"]*40)); teclea(texto); teclado_fuera()
def baja(): sh("input swipe 540 1700 540 700 400"); time.sleep(1)
def imagen(): return Image.open(io.BytesIO(adb("exec-out", "screencap", "-p"))).convert("RGB")
def color(c, img=None):
    """Porcentaje de la pantalla con el color de una foto de prueba."""
    p = list((img or imagen()).resize((108, 240), Image.NEAREST).getdata())
    return round(100 * sum(all(abs(a-b) < 40 for a, b in zip(x, c)) for x in p) / len(p), 1)
def foto(nombre):
    time.sleep(1)
    try: imagen().save(f"{OUT}/{nombre}.png")
    except OSError: print("sin captura:", nombre, "(la pantalla del sistema no la deja)", flush=True)
def espera_color(c, minimo, espera=20):
    fin = time.time() + espera
    while (v := color(c)) < minimo:
        if time.time() > fin: raise Fallo(f"la foto no se ve ({v} % de la pantalla)")
        time.sleep(1)
    return v
def exige(ok, msg):
    if not ok: raise Fallo(msg)
def delante(): return sh("dumpsys activity activities | grep -E 'mResumedActivity|topResumedActivity|ResumedActivity:' | head -1")
def abre():
    sh(f"am start -W -n {PKG}/com.appparejas.MainActivity"); time.sleep(3)
def codigo_en_pantalla(patron):
    for t in textos():
        t = re.sub(r"[\s-]", "", t) if patron.startswith("[0-9A-Z]") else t.strip()
        if re.fullmatch(patron, t): return t
    raise Fallo(f"no hay código en pantalla: {textos()}")
def entra(clave):
    toca("Ya tengo cuenta"); escribe("Correo", MAIL); escribe("Contraseña", clave); toca("Iniciar sesión", n=1)
def cierra_sesion():
    toca("Más opciones"); toca("Cerrar sesión"); busca("Ya tengo cuenta")

def paso(nombre, f, critico=False):
    t = time.time(); r = {"paso": nombre, "ok": True, "detalle": ""}
    try: r["detalle"] = str(f() or "")
    except SinProbar as e: r.update(ok=None, detalle=str(e))
    except Exception as e:
        r.update(ok=False, detalle=str(e) if isinstance(e, Fallo) else traceback.format_exc()[-900:])
        try: foto("fallo-" + f.__name__)
        except Exception: pass
    r["s"] = round(time.time() - t); resultados.append(r)
    print({True: "OK    ", False: "FALLO ", None: "SIN PROBAR"}[r["ok"]], nombre, "·", r["detalle"], flush=True)
    json.dump({"api": API, "pasos": resultados}, open(f"{OUT}/resultado.json", "w"), ensure_ascii=False, indent=1)
    if critico and not r["ok"]: raise SystemExit(cierre())
def al_grupo():
    """Vuelve a la pantalla del grupo desde donde haya quedado un paso."""
    if PKG in delante() and hay("Hacer foto"): return
    sh(f"am force-stop {PKG}"); abre()
    try: toca("Escapadas"); busca("Hacer foto")
    except Fallo as e: print("aviso: no vuelve al grupo ·", e, flush=True)
def cierre():
    c = sh("logcat -d -b crash"); a = sh("logcat -d -s ActivityManager:E | grep -i 'ANR in " + PKG + "'")
    json.dump({"api": API, "pasos": resultados}, open(f"{OUT}/resultado.json", "w"), ensure_ascii=False, indent=1)
    mal = [r["paso"] for r in resultados if r["ok"] is False]
    print(f"\nAndroid API {API}: {sum(r['ok'] is True for r in resultados)} de {len(resultados)} pasos bien. Fallan: {mal}")
    print("caídas de la app:", c if PKG in c else "ninguna", "| bloqueos (ANR):", a or "ninguno")
    return 1 if mal or PKG in c or a else 0

# --- preparación ---
for s in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"): sh(f"settings put global {s} 0")
sh("settings put global hide_error_dialogs 1"); sh("settings put secure autofill_service null"); sh("settings put system screen_off_timeout 1800000")
if API >= 33: sh(f"cmd locale set-app-locales {PKG} --user 0 --locales es-ES")
sh("logcat -b all -c")

# --- registro y código por correo ---
def bienvenida():
    abre(); busca("Crear cuenta con correo", espera=60); foto("01-bienvenida")
def registro():
    toca("Crear cuenta con correo")
    escribe("Tu nombre", "Marta"); escribe("Correo", MAIL); escribe("Contraseña", CLAVE)
    exige(not activo("Crear cuenta"), "deja crear la cuenta sin fecha de nacimiento")
    y = caja(busca("Solo para mayores de 18 años."))[1]
    d = float(re.findall(r"\d+", sh("wm density"))[-1]) / 160
    sh(f"input tap 400 {int(y - 40*d)}"); time.sleep(1.5); toca("15", exacto=False); foto("02-fecha"); toca("Aceptar")
    toca("Crear cuenta"); busca("Verifica tu correo")
    exige(not ctl("estado", email=MAIL)["verificado"], "la cuenta nace verificada")
def codigo_malo():
    bueno = ctl("correo", para=MAIL)["codigo"]
    malo = "000000" if bueno != "000000" else "111111"
    escribe("Código", malo); toca("Verificar"); busca("Código incorrecto", exacto=False); foto("03-codigo-malo")
    exige(not ctl("estado", email=MAIL)["verificado"], "un código malo verifica la cuenta")
def codigo_bueno():
    toca("Reenviar código"); busca("Te enviamos un código nuevo.")
    c = ctl("correo", para=MAIL, n=1)
    reescribe("000000" if hay("000000") else "111111", c["codigo"]); toca("Verificar"); busca("Acepto")
    exige(ctl("estado", email=MAIL)["verificado"], "la cuenta no queda verificada")
    return "asunto del correo: " + c["asunto"]
def terminos():
    foto("04-terminos"); toca("Leer los términos completos"); time.sleep(4); d = delante()
    exige(PKG not in d, "el enlace a los términos no abre el navegador")
    for _ in range(3):
        if PKG in delante(): break
        sh("input keyevent 4"); time.sleep(1.5)
    if PKG not in delante(): abre()
    toca("Acepto"); busca("Guarda tu código de recuperación")
    exige(ctl("estado", email=MAIL)["terminos"], "el servidor no guarda que se aceptaron")
recuperacion = {}
B64 = r"[A-Za-z0-9+/]{22}=="
def codigo_recuperacion():
    exige(not activo("Continuar"), "deja seguir sin marcar que se guardó")
    a = codigo_en_pantalla(B64); sh(f"am force-stop {PKG}"); abre()
    busca("Guarda tu código de recuperación"); b = codigo_en_pantalla(B64)
    exige(a == b, "al reabrir enseña otro código")
    exige(ctl("estado", email=MAIL)["copia"], "la copia de la clave no está en el servidor")
    recuperacion["codigo"] = b; x = caja(busca("Lo guardé en un lugar seguro"))
    sh(f"input tap {x[0]-50} {(x[1]+x[3])//2}"); time.sleep(.5); toca("Continuar"); busca("Nuevo grupo"); foto("05-grupos")
    return "cerrar la app antes de guardarlo no lo pierde"
def crea_grupo():
    toca("Nuevo grupo"); escribe("Nombre del grupo (pareja, familia, equipo…)", "Escapadas"); toca("Crear grupo")
    busca("Esperando a que alguien se una…"); foto("06-invitar")
    ctl("entra", codigo=codigo_en_pantalla(r"[0-9A-Z]{24}")); time.sleep(6)
    if not hay("Hacer foto"): sh("input keyevent 4")
    al_grupo(); busca("Hacer foto")

# --- fotos tapadas ---
def pedidas(): return sum("/content" in p for p in ctl("peticiones")["lista"])
def tapada():
    toca("Toca para ver"); busca("Ver foto"); busca("Esta foto está tapada. Puede ser íntima."); foto("07-tapada")
    exige(color(MAGENTA) == 0, "la foto se ve antes de pulsar «Ver foto»"); exige(pedidas() == 0, "la foto se descarga estando tapada")
    toca("Ver foto"); v = espera_color(MAGENTA, 40); foto("08-ver-foto"); toca("Cerrar"); time.sleep(1)
    busca("Foto tapada"); exige(color(MAGENTA) == 0, "en el grupo se ve la foto"); foto("09-grupo-tapado")
    return f"tapada 0 % y sin descargar; tras «Ver foto», {v} % de la pantalla"
def mostrar_todas():
    toca("Mostrar"); busca("¿Mostrar todas las fotos?"); foto("10-mostrar"); toca("Cancelar"); time.sleep(1)
    exige(color(MAGENTA) == 0, "cancelar destapa las fotos")
    toca("Mostrar"); toca("Mostrar", n=nodos_de("Mostrar") - 1); espera_color(MAGENTA, 1); foto("11-destapadas")
    toca("Tapar"); time.sleep(1); exige(color(MAGENTA) == 0, "«Tapar» no tapa")
    toca("Mostrar"); toca("Mostrar", n=nodos_de("Mostrar") - 1); espera_color(MAGENTA, 1)
    sh("input keyevent 4"); toca("Escapadas"); busca("Foto tapada"); exige(color(MAGENTA) == 0, "al volver al grupo siguen a la vista")
def nodos_de(t): return sum(n.get("text") == t for n in nodos())

# --- subir ---
def comprueba_subida(antes):
    fin = time.time() + 40
    while ctl("estado", email=MAIL)["fotosSuyas"] <= antes:
        if time.time() > fin: raise Fallo(f"la foto no llega al servidor. En pantalla: {textos()}")
        time.sleep(1)
    f = ctl("confirma")["fotos"][-1]
    exige(f["jpg"], "la otra persona no puede abrir la foto"); exige(not f["enClaro"], "la foto llega al servidor sin cifrar")
    return f"cifrada en el servidor y la otra persona la abre ({f['bytes']//1024} KB)"
def galeria():
    antes = ctl("estado", email=MAIL)["fotosSuyas"]
    toca("Galería"); time.sleep(5); foto("12-galeria")
    c = [n for n in nodos() if re.search(r"(Photo|Foto) (taken|tomada|hecha|capturada)|verde|Media item", (n.get("content-desc") or "") + (n.get("text") or ""), re.I)]
    exige(c, f"no encuentro la foto en el selector: {textos()}"); pulsa(c[0]); time.sleep(3)
    if PKG not in delante() or not hay("Hacer foto"):
        for t in ("Done", "Listo", "Add (1)", "Añadir (1)", "Hecho"):
            if hay(t): toca(t); break
    busca("Hacer foto"); r = comprueba_subida(antes)
    time.sleep(4); toca("Foto tapada", n=0)
    if not hay("Ver foto"): busca("Ver foto")
    propia = not hay("Denunciar"); toca("Ver foto"); time.sleep(3)
    v, m = color(VERDE), color(MAGENTA); toca("Cerrar")
    exige(v > 40 or m > 40, "la foto subida no se ve"); exige(not (v > 40) or propia, "ofrece denunciar una foto propia")
    return r
def camara_sola():
    """¿Hace fotos la cámara del emulador fuera de la app? Distingue un fallo de Bóveda de uno del emulador."""
    cuantas = lambda: int(sh("find /sdcard/DCIM -name '*.jpg' | wc -l") or 0)
    antes = cuantas(); sh("am start -W -a android.media.action.STILL_IMAGE_CAMERA"); time.sleep(6)
    for _ in range(2):
        d = next((n for n in nodos() if re.search("shutter", n.get("resource-id", ""), re.I)), None)
        if d: pulsa(d); time.sleep(8)
    return cuantas() > antes
def camara_intent():
    """Lo mismo que pide Bóveda (IMAGE_CAPTURE), pero pedido desde fuera de Bóveda."""
    sh("logcat -c; am start -W -a android.media.action.IMAGE_CAPTURE"); time.sleep(8); foto("diag-intent-1")
    for i in range(3):
        d = next((n for n in nodos() if re.search("shutter", n.get("resource-id", ""), re.I)), None)
        if not d: break
        print("disparador", d["resource-id"], d["enabled"], d["clickable"], d["bounds"]); pulsa(d); time.sleep(10)
        print("tras disparar", [(n["resource-id"], n["content-desc"], n["enabled"]) for n in nodos() if n["resource-id"] or n["content-desc"]]); foto(f"diag-intent-{i+2}")
    print(sh("logcat -d | grep -iE 'camera|CAM_|capture' | grep -v 'EmulatedCamera_' | tail -70"))
def camara():
    antes = ctl("estado", email=MAIL)["fotosSuyas"]; toca("Hacer foto"); time.sleep(6)
    for _ in range(6):                                     # permisos y avisos de la primera vez
        ns = nodos(); b = next((n for n in ns if (n.get("text") or n.get("content-desc") or "").strip().lower() in
            ("while using the app", "mientras se usa la app", "allow", "permitir", "next", "siguiente", "got it", "entendido", "ok", "continue", "no thanks")), None)
        if not b: break
        pulsa(b); time.sleep(1.5)
    foto("13-camara")
    d = next((n for n in nodos() if re.search("shutter", n.get("resource-id", "") + (n.get("content-desc") or ""), re.I)), None)
    exige(d, f"no encuentro el disparador: {textos()}")
    for _ in range(3):                                     # la cámara simulada tarda, sobre todo en Android 8
        pulsa(d); h = None; fin = time.time() + 12
        while not h and time.time() < fin:
            h = next((n for n in nodos() if re.search("done|listo|hecho|confirm", n.get("resource-id", "") + (n.get("content-desc") or ""), re.I)), None)
        if h: break
    if not h: print(sh("logcat -d | grep -iE 'CAM_|camera2|capture' | tail -60")); camara_intent()
    if not h and not camara_sola(): raise SinProbar("la cámara de este emulador no dispara ni abierta por su cuenta, sin Bóveda")
    exige(h, f"no encuentro «Listo»: {textos()}"); pulsa(h); busca("Hacer foto"); return comprueba_subida(antes)

# --- denunciar ---
def denunciar():
    for i in range(nodos_de("Foto tapada")):
        toca("Foto tapada", n=i); busca("Ver foto")
        if hay("Denunciar"): break
        toca("Cerrar")
    toca("Denunciar"); busca("Denunciar esta foto"); exige(not activo("Enviar"), "deja enviar sin motivo")
    toca("Foto íntima sin permiso"); escribe("Qué ha pasado (opcional)", "prueba"); foto("14-denunciar")
    toca("Enviar"); busca("Denuncia enviada. La revisaremos."); foto("15-denuncia-enviada")
    d = ctl("estado", email=MAIL)["denuncias"]
    exige(d == [{"reason": "consent", "details": "prueba", "foto": 1, "aLucia": 1}], f"denuncia mal guardada: {d}")
    c = ctl("correo", para="denuncias@example.com"); exige("consent" in c["cuerpo"] and "prueba" in c["cuerpo"], f"correo mal: {c}")
    exige(MAIL not in c["cuerpo"], "el correo de la denuncia lleva direcciones")
    return "guardada y con aviso por correo: " + c["asunto"]

# --- bloqueo de pantalla ---
def bloqueo():
    try:
        sh("locksettings set-pin 1234"); sh("input keyevent 3"); time.sleep(33); abre(); time.sleep(2); foto("16-bloqueo")
        exige(not hay("Hacer foto"), "a los 30 s en segundo plano no pide desbloqueo")
        for _ in range(4):                      # el primer «atrás» puede cerrar solo el teclado del PIN
            if hay("Desbloquear"): break
            sh("input keyevent 4"); time.sleep(2)
        exige(hay("Desbloquear") and not hay("Hacer foto"), f"cancelar el PIN deja entrar: {textos()}")
        foto("17-bloqueada"); toca("Desbloquear"); time.sleep(2); teclea("1234"); sh("input keyevent 66"); busca("Hacer foto"); busca("Foto tapada")
        exige(color(MAGENTA) == 0 and color(VERDE) == 0, "al desbloquear las fotos salen a la vista")
        return "con PIN; al volver las fotos siguen tapadas"
    finally: sh("locksettings clear --old 1234")

# --- sin conexión, borrar una foto ---
def sin_servidor():
    red(False)
    try: time.sleep(5); exige(hay("Foto tapada"), f"sin conexión pierde la pantalla: {textos()}")
    finally: red(True)
    time.sleep(6); exige(hay("Hacer foto"), "no se recupera al volver la conexión")
def red(on):
    sh(f"svc wifi {'enable' if on else 'disable'}"); sh(f"svc data {'enable' if on else 'disable'}"); time.sleep(8 if on else 2)
def deshacer():
    toca("Foto tapada"); toca("Borrar esta foto"); busca("Deshacer"); foto("18-deshacer"); toca("Deshacer"); busca("Borrado cancelado.")

# --- contraseña, móvil nuevo y borrar la cuenta ---
def contrasena():
    sh("input keyevent 4"); busca("Nuevo grupo"); cierra_sesion()
    toca("Ya tengo cuenta"); escribe("Correo", MAIL); toca("Olvidé mi contraseña"); busca("Restablece tu contraseña")
    c = ctl("correo", para=MAIL, n=2); escribe("Código", c["codigo"]); escribe("Contraseña nueva", CLAVE2); foto("19-contrasena"); toca("Cambiar contraseña")
    busca("Contraseña cambiada. Ya puedes iniciar sesión."); al_inicio(); entra(CLAVE); busca("Correo o contraseña incorrectos.")
    al_inicio(); entra(CLAVE2); busca("Acepto"); toca("Acepto"); toca("Escapadas"); busca("Foto tapada")
    return "asunto del correo: " + c["asunto"] + "; la anterior ya no entra"
def al_inicio():
    for _ in range(3):
        if hay("Crear cuenta con correo"): return
        sh("input keyevent 4"); time.sleep(1)
def movil_nuevo():
    sh(f"pm clear {PKG}")
    if API >= 33: sh(f"cmd locale set-app-locales {PKG} --user 0 --locales es-ES")
    abre(); busca("Ya tengo cuenta", espera=60); entra(CLAVE2); toca("Acepto"); busca("Recupera el acceso"); foto("20-recuperar")
    escribe("Código de recuperación", "AAAAAAAAAAAAAAAAAAAAAA=="); toca("Recuperar"); busca("Ese código de recuperación no corresponde a esta cuenta.")
    reescribe("AAAAAAAAAAAAAAAAAAAAAA==", recuperacion["codigo"]); toca("Recuperar"); toca("Escapadas"); busca("Foto tapada")
    toca("Mostrar"); toca("Mostrar", n=nodos_de("Mostrar") - 1); espera_color(MAGENTA, 1); foto("21-recuperadas")
    return "con el código vuelven el grupo y las fotos; con uno falso, no"
def borrar_cuenta():
    antes = ctl("estado", email=MAIL)
    sh("input keyevent 4"); busca("Nuevo grupo"); toca("Más opciones"); toca("Eliminar mi cuenta"); busca("Eliminar tu cuenta"); foto("22-eliminar")
    toca("Cancelar"); exige(ctl("estado", email=MAIL)["existe"], "cancelar borra la cuenta")
    toca("Más opciones"); toca("Eliminar mi cuenta"); toca("Eliminar"); busca("Crear cuenta con correo"); foto("23-eliminada")
    d = ctl("estado", email=MAIL)
    exige(not d["existe"] and d["fotosSuyas"] == 0 and d["integrantes"] == 1 and d["archivos"] == d["fotos"], f"quedan restos: {d}")
    entra(CLAVE2); busca("Correo o contraseña incorrectos.")
    return f"borradas la cuenta y sus {antes['fotosSuyas']} fotos, también los archivos; lo de la otra persona sigue"
def ingles():
    sh(f"am force-stop {PKG}"); sh(f"cmd locale set-app-locales {PKG} --user 0 --locales en-GB"); abre(); busca("Continue with Google", espera=40); foto("24-ingles")

# --- actualizar desde la 0.20.1 (la del APK publicado en GitHub) sin perder nada ---
def version(): return re.search(r"versionName=(\S+)", sh(f"dumpsys package {PKG}")).group(1)
def guarda_codigo():
    """La pantalla del código de recuperación, si sale."""
    for _ in range(6):
        if hay("Guarda tu código de recuperación"): break
        if hay("Nuevo grupo") or hay("Escapadas"): time.sleep(2)
    if not hay("Guarda tu código de recuperación"): return False
    recuperacion["codigo"] = codigo_en_pantalla(B64); x = caja(busca("Lo guardé en un lugar seguro"))
    sh(f"input tap {x[0]-50} {(x[1]+x[3])//2}"); time.sleep(.5); toca("Continuar"); return True
def vieja_entra():
    escribe("Código", ctl("correo", para=MAIL)["codigo"]); toca("Verificar"); s = guarda_codigo(); busca("Nuevo grupo")
    return f"versión {version()}; enseña el código de recuperación: {'sí' if s else 'no'}; copia en el servidor: {'sí' if ctl('estado', email=MAIL)['copia'] else 'no'}"
def vieja_foto():
    crea_grupo(); toca("Toca para ver"); espera_color(MAGENTA, 40); foto("a1-antes"); toca("Cerrar")
def instala_encima():
    s = subprocess.run(["adb", "install", "-r", "/tmp/apks/prueba.apk"], capture_output=True, text=True, timeout=180)
    exige("Success" in s.stdout, s.stdout + s.stderr); abre(); return "queda la " + version()
def conserva():
    exige(not hay("Crear cuenta con correo"), "la sesión se pierde"); toca("Acepto"); s = guarda_codigo(); toca("Escapadas")
    toca("Foto tapada"); toca("Ver foto"); v = espera_color(MAGENTA, 40); foto("a2-despues"); toca("Cerrar")
    exige(ctl("estado", email=MAIL)["copia"], "sigue sin copia de recuperación en el servidor")
    return f"sesión, clave y foto siguen ({v} % de la pantalla); pide guardar un código nuevo: {'sí' if s else 'no'}"
def recupera_tras_actualizar():
    sh(f"pm clear {PKG}"); sh(f"cmd locale set-app-locales {PKG} --user 0 --locales es-ES"); abre(); entra(CLAVE); toca("Acepto")
    busca("Recupera el acceso"); escribe("Código de recuperación", recuperacion["codigo"]); toca("Recuperar"); toca("Escapadas")
    toca("Foto tapada"); toca("Ver foto"); espera_color(MAGENTA, 40)
if len(sys.argv) > 2 and sys.argv[2] == "actualizar":
    paso("0.20.1: bienvenida", bienvenida, critico=True)
    paso("0.20.1: registro", registro, critico=True)
    paso("0.20.1: código por correo", vieja_entra, critico=True)
    paso("0.20.1: grupo con una foto", vieja_foto, critico=True)
    paso("Instalar la nueva encima", instala_encima, critico=True)
    paso("Conserva sesión, clave y foto", conserva)
    paso("Recuperar la cuenta después en otro móvil", recupera_tras_actualizar)
    sys.exit(cierre())

# Android 8 no deja elegir idioma por app: ahí todo el sistema va en español (ver recorrido.sh).
paso("Abre y sale la bienvenida", bienvenida, critico=True)
paso("Registro con correo", registro, critico=True)
paso("Código equivocado: lo rechaza", codigo_malo)
paso("Código reenviado por correo: entra", codigo_bueno, critico=True)
paso("Términos: enlace y aceptar", terminos, critico=True)
paso("Código de recuperación", codigo_recuperacion, critico=True)
paso("Crear grupo y que entre otra persona", crea_grupo, critico=True)
if len(sys.argv) > 2 and sys.argv[2] == "camara": paso("Hacer una foto con la cámara", camara); sys.exit(cierre())
paso("Foto tapada hasta pulsar «Ver foto»", tapada); al_grupo()
paso("Mostrar todas, taparlas y volver al grupo", mostrar_todas); al_grupo()
paso("Subir una foto de la galería", galeria); al_grupo()
paso("Hacer una foto con la cámara", camara); al_grupo()
paso("Denunciar una foto", denunciar); al_grupo()
paso("Borrar una foto y deshacer", deshacer); al_grupo()
paso("Quedarse sin conexión y volver", sin_servidor); al_grupo()
paso("Bloqueo al volver a la app", bloqueo); al_grupo()
print("memoria:", re.sub(r"\s+", " ", sh(f"dumpsys meminfo {PKG} | grep -E 'TOTAL PSS|TOTAL RSS|TOTAL ' | head -1")))
paso("Cambiar la contraseña por correo", contrasena)
paso("Móvil nuevo: recuperar la cuenta con el código", movil_nuevo)
paso("Eliminar la cuenta", borrar_cuenta)
if API >= 33: paso("En inglés", ingles)
sys.exit(cierre())
