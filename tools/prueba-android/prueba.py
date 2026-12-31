"""Recorre la app en un emulador contra servidor.mjs y comprueba cada paso. Uso: prueba.py SALIDA [actualizar|llave|capturas] (con adb y la app instalada).

Las fotos de prueba son de un solo color: así se puede saber, mirando los píxeles, si una foto se ve o está tapada.
Un paso que falla no corta el resto. Deja SALIDA/resultado.json y una captura por paso."""
import io, json, os, re, subprocess, sys, time, traceback, urllib.error, urllib.parse, urllib.request
import xml.etree.ElementTree as ET
import cv2, numpy
from PIL import Image

OUT, PKG, MAIL = sys.argv[1], "com.boveda.app.apk", "marta@example.com"
MAGENTA, VERDE, CIAN = (255, 0, 255), (0, 255, 0), (0, 255, 255)      # foto de Lucía, foto de este móvil, miniatura de Lucía
TAPADA, NUEVA = "Foto tapada. ", "Foto nueva. "      # el cuadro dice además de quién es y a qué hora llegó
CLAVE, CLAVE2 = "ejemplo-1234", "ejemplo-5678"
os.makedirs(OUT, exist_ok=True)
resultados = []

class Fallo(Exception): pass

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
    toca(texto_actual_o_campo); sh("input keyevent 123"); sh("input keyevent " + " ".join(["67"]*40 + ["112"]*40)); teclea(texto)   # hacia los dos lados: si ocupa dos líneas, «fin» es el de la línea
    teclado_fuera()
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
    except Exception as e:
        r.update(ok=False, detalle=str(e) if isinstance(e, Fallo) else traceback.format_exc()[-900:])
        try: foto("fallo-" + f.__name__)
        except Exception: pass
    r["s"] = round(time.time() - t); resultados.append(r)
    print(("OK    " if r["ok"] else "FALLO "), nombre, "·", r["detalle"], flush=True)
    json.dump({"api": API, "pasos": resultados}, open(f"{OUT}/resultado.json", "w"), ensure_ascii=False, indent=1)
    if critico and not r["ok"]: raise SystemExit(cierre())
def al_grupo():
    """Vuelve a la pantalla del grupo desde donde haya quedado un paso."""
    if PKG in delante() and hay("Hacer foto") and hay("Escapadas"): return
    sh(f"am force-stop {PKG}"); abre()
    try: toca("Escapadas"); busca("Hacer foto")
    except Fallo as e: print("aviso: no vuelve al grupo ·", e, flush=True)
def cierre():
    c = sh("logcat -d -b crash"); a = sh("logcat -d -s ActivityManager:E | grep -i 'ANR in " + PKG + "'")
    json.dump({"api": API, "pasos": resultados}, open(f"{OUT}/resultado.json", "w"), ensure_ascii=False, indent=1)
    mal = [r["paso"] for r in resultados if not r["ok"]]
    print(f"\nAndroid API {API}: {len(resultados)-len(mal)} de {len(resultados)} pasos bien. Fallan: {mal}")
    print("caídas de la app:", c if PKG in c else "ninguna", "| bloqueos (ANR):", a or "ninguno")
    return 1 if mal or PKG in c or a else 0

# --- preparación ---
for s in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"): sh(f"settings put global {s} 0")
sh("settings put global hide_error_dialogs 1"); sh("settings put secure autofill_service null"); sh("settings put system screen_off_timeout 1800000")
if API >= 33: sh(f"cmd locale set-app-locales {PKG} --user 0 --locales es-ES")
# La cámara de Android, la primera vez, pide sus permisos y después abre el modo normal en vez del que pidió la app:
# la foto se queda en la galería y no vuelve. Con los permisos ya dados (como en un móvil en uso) no pasa.
for x in ("CAMERA", "RECORD_AUDIO", "READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE", "ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"):
    sh(f"pm grant com.android.camera2 android.permission.{x}")
sh("logcat -b all -c")

# --- registro y código por correo ---
def bienvenida():
    abre(); busca("Crear cuenta con correo", espera=60); foto("01-bienvenida")
def registro():
    toca("Crear cuenta con correo")
    escribe("Tu nombre", "Marta"); escribe("Correo", MAIL); escribe("Contraseña", CLAVE)
    foto("01b-registro")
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
B64, NUEVO = r"[A-Za-z0-9+/]{22}==", r"[0-9A-Z]{26}"      # hasta la 0.24.0 y desde la 0.25.0
def codigo_recuperacion():
    foto("04b-recuperacion"); a = codigo_en_pantalla(NUEVO); sh(f"am force-stop {PKG}"); abre()
    busca("Guarda tu código de recuperación"); b = codigo_en_pantalla(NUEVO)
    exige(a == b, "al reabrir enseña otro código")
    exige(ctl("estado", email=MAIL)["copia"], "la copia de la clave no está en el servidor")
    recuperacion["codigo"] = b; toca("Copiar código"); foto("04c-copiado")
    toca("Guardar en mi gestor de contraseñas"); time.sleep(6); foto("04d-gestor")
    aviso = hay("No se pudo guardar en el gestor", exacto=False)     # el emulador no tiene cuenta: lo normal es esto
    for _ in range(3):
        if hay("Recordármelo mañana") or hay("Nuevo grupo"): break
        sh("input keyevent 4"); time.sleep(2)
    exige(hay("Recordármelo mañana"), f"sin guardarlo pierde el código: {textos()}")
    toca("Recordármelo mañana"); busca("Nuevo grupo"); busca("Falta guardar tu código de recuperación"); foto("05-grupos")
    sh(f"am force-stop {PKG}"); abre(); busca("Falta guardar tu código de recuperación"); toca("Ver")
    exige(codigo_en_pantalla(NUEVO) == b, "al volver enseña otro código"); toca("Ya lo tengo guardado"); busca("Nuevo grupo")
    exige(not hay("Falta guardar tu código de recuperación"), "sigue avisando después de guardarlo")
    return "cerrar la app o dejarlo para mañana no lo pierde; sin gestor de contraseñas lo dice: " + ("sí" if aviso else "no salió el aviso, ver 04d")
def nuevo_grupo():
    toca("Nuevo grupo"); escribe("Nombre del grupo (pareja, familia, equipo…)", "Escapadas"); toca("Crear grupo")
def grupo_solo():
    nuevo_grupo(); busca("¿Con quién lo compartes?"); foto("06-grupo-solo"); elige_de_galeria()
    fin = time.time() + 40
    while ctl("estado", email=MAIL)["fotosSuyas"] < 1:
        if time.time() > fin: raise Fallo(f"la foto no llega al servidor. En pantalla: {textos()}")
        time.sleep(1)
    toca(TAPADA + "Tú", exacto=False); toca("Ver foto"); v = espera_color(VERDE, 40); toca("Cerrar"); busca("¿Con quién lo compartes?"); foto("06b-solo-con-foto")
    return f"sin nadie más la foto se guarda y se ve ({v} % de la pantalla)"
def invita():
    toca("Enviar invitación"); time.sleep(4); foto("06c-compartir"); exige(PKG not in delante(), "no se abre el menú de compartir")
    for _ in range(3):
        if PKG in delante(): break
        sh("input keyevent 4"); time.sleep(1.5)
    exige(not hay("Añadir a alguien"), "al compartir se abre también la hoja del código")
    toca("Enseñar QR o código"); busca("Añadir a alguien"); time.sleep(1); foto("06d-invitar")
    exige(hay("Caduca el", exacto=False), "no dice cuándo caduca")
    codigo = codigo_en_pantalla(r"[0-9A-Z]{24}")
    qr = cv2.QRCodeDetector().detectAndDecode(numpy.array(imagen())[:, :, ::-1])[0]
    exige(qr == enlace_de(codigo), f"el QR no lleva el enlace: {qr!r}")
    sh("input keyevent 4"); ctl("entra", codigo=codigo); al_grupo(); busca(NUEVA + "Lucía", exacto=False); exige(not hay("¿Con quién lo compartes?"), "la tarjeta sigue con dos personas")
    foto("06e-grupo-dos"); return "el QR se lee y la otra persona entra con el código"
def enlace_de(codigo): return f"https://sebaandrada-cell.github.io/boveda-web/i/#{codigo[:8]}-{codigo[8:]}"
def crea_grupo_viejo():
    nuevo_grupo(); busca("Esperando a que alguien se una…"); ctl("entra", codigo=codigo_en_pantalla(r"[0-9A-Z]{24}")); time.sleep(6)
    if not hay("Hacer foto"): sh("input keyevent 4")
    al_grupo(); busca("Hacer foto")

# --- entrar en otro grupo ---
def pega_mensaje():
    sh("input keyevent 4"); busca("Nuevo grupo"); c = otro["codigo"] = ctl("grupo", nombre="Cena")["codigo"]
    malo = c[:-1] + ("A" if c[-1] != "A" else "B")
    toca("Tengo una invitación"); escribe("Código de invitación", malo); toca("Unirme"); busca("El código no es correcto", exacto=False); foto("18b-codigo-malo")
    exige(hay(malo), f"al fallar borra lo escrito: {textos()}")
    # `input text` manda teclas sueltas, no pega: a veces la última llega dos veces, justo cuando la app cambia el campo por el código.
    actual = malo
    for intento in range(3):
        reescribe(actual, "Te invito a mi grupo: " + enlace_de(c))
        if hay(c): break
        actual = next((t for t in textos() if t.startswith(c)), None)
        exige(actual and intento < 2, f"no saca el código del mensaje: {textos()}")
        print(f"tecla repetida al escribir el mensaje, intento {intento + 1}: {actual}")
    foto("18c-mensaje-pegado")
    return "el código equivocado se queda para corregirlo y del mensaje entero saca el código"
otro = {}
def abre_enlace(): sh(f"am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d 'boveda://invite/{otro['codigo']}' {PKG}")
def entra_con_enlace():
    abre_enlace(); busca("¿Entrar en este grupo?"); foto("18d-enlace"); toca("Ahora no"); time.sleep(6)
    exige(hay("Nuevo grupo") and not hay("Cena"), "«Ahora no» entra en el grupo")
    sh(f"am force-stop {PKG}"); abre_enlace(); toca("Entrar", espera=40); busca("Hacer foto"); busca("Cena"); foto("18e-dentro")
    sh("input keyevent 4"); busca("Nuevo grupo"); busca("Escapadas"); return "pregunta antes; con la app abierta y con la app cerrada"

# --- fotos tapadas ---
def pedidas(que="/content"): return sum(que in p for p in ctl("peticiones")["lista"])
def tapada():
    antes = pedidas(); toca(NUEVA, exacto=False); busca("Ver foto"); busca("Esta foto está tapada. Puede ser íntima."); foto("07-tapada")
    exige(color(MAGENTA) == 0, "la foto se ve antes de pulsar «Ver foto»"); exige(pedidas() == antes, "la foto se descarga estando tapada")
    toca("Ver foto"); v = espera_color(MAGENTA, 40); foto("08-ver-foto"); toca("Cerrar"); time.sleep(1)
    busca(TAPADA + "Lucía", exacto=False); exige(not hay(NUEVA, exacto=False), "después de verla sigue como nueva"); exige(color(MAGENTA) == 0, "en el grupo se ve la foto"); foto("09-grupo-tapado")
    return f"tapada 0 % y sin descargar; tras «Ver foto», {v} % de la pantalla"
def mostrar_todas():
    toca("Mostrar todas las fotos"); busca("¿Mostrar todas las fotos?"); foto("10-mostrar"); toca("Cancelar"); time.sleep(1)
    exige(color(MAGENTA) == 0, "cancelar destapa las fotos")
    muestra(); espera_color(MAGENTA, 1); foto("11-destapadas")
    toca("Tapar las fotos"); time.sleep(1); exige(color(MAGENTA) == 0, "el ojo no las vuelve a tapar")
    muestra(); espera_color(MAGENTA, 1)
    sh("input keyevent 4"); toca("Escapadas"); busca(TAPADA, exacto=False); exige(color(MAGENTA) == 0, "al volver al grupo siguen a la vista")
def muestra(): toca("Mostrar todas las fotos"); toca("Mostrar")
def cuadros(): return [n["content-desc"] for n in nodos() if (n.get("content-desc") or "").startswith(("Foto tapada. ", "Foto nueva. ", "Foto compartida. "))]
def desliza(a_la_siguiente=True): x = (900, 150) if a_la_siguiente else (150, 900); sh(f"input swipe {x[0]} 1000 {x[1]} 1000 250"); time.sleep(1.5)

def ampliada():
    """La foto de prueba, sin ampliar, no llega a la franja de arriba, que deja ver lo que tiene debajo."""
    return imagen().getpixel((540, 150))[1] > 40
def amplia(si):
    """Doble toque. Cada «input» tarda en arrancar, así que se lanzan los dos casi a la vez y se repite si no salió."""
    for i in range(12):
        sh(f"input tap 540 1000 & sleep {(.12, .2, .05)[i % 3]}; input tap 540 1000; wait"); time.sleep(1.5)
        if ampliada() == si: return
    raise Fallo(f"el doble toque no {'amplía' if si else 'reduce'} la foto")

# --- lo nuevo arriba, miniaturas y pasar de una a otra ---
def orden_y_miniaturas():
    ctl("sube"); busca(NUEVA + "Lucía", exacto=False); time.sleep(4); foto("11b-lo-nuevo-arriba"); c = cuadros()
    exige(c[0].startswith(NUEVA + "Lucía"), f"la más nueva no sale la primera: {c}"); exige(len(c) == 3, f"faltan fotos: {c}")
    exige(c[-1].startswith(TAPADA + "Lucía"), f"la de hace tres días no sale la última: {c}")
    exige(all(re.search(r", \d{1,2}:\d\d", x) for x in c), f"no dice la hora: {c}")
    t = textos(); exige("Hoy" in t and any(re.search(r"^(Lunes|Martes|Miércoles|Jueves|Viernes|Sábado|Domingo),? \d", x) for x in t), f"no separa por días: {t}")
    toca(NUEVA, exacto=False); busca("Ver foto"); busca("Lucía · Hoy", exacto=False); busca("1 de 3")
    antes = pedidas(); desliza(); busca("Tú · Hoy", exacto=False); busca("Ver foto"); exige(pedidas() == antes, "al pasar descarga una foto tapada")
    toca("Ver foto"); espera_color(VERDE, 40); foto("11c-siguiente")
    exige(not ampliada(), "la foto sale ya ampliada"); amplia(True); desliza(); exige(hay("Tú · Hoy", exacto=False), "con la foto ampliada, arrastrar cambia de foto")
    amplia(False)
    desliza(); busca("3 de 3"); busca("Ver foto"); desliza(False); busca("Tú · Hoy", exacto=False); espera_color(VERDE, 40)
    desliza(False); toca("Ver foto"); v = espera_color(MAGENTA, 40); toca("Cerrar"); time.sleep(1)
    exige(not hay(NUEVA, exacto=False), "después de verla sigue como nueva")
    antes, minis = pedidas(), pedidas("/thumb 200"); muestra(); espera_color(CIAN, 1); espera_color(VERDE, 1); espera_color(MAGENTA, 1); foto("11d-miniaturas")
    exige(pedidas("/thumb 200") - minis == 2, f"miniaturas pedidas: {pedidas('/thumb 200') - minis}, tendrían que ser 2")
    exige(pedidas() - antes <= 1, f"la cuadrícula descarga fotos enteras teniendo miniatura: {pedidas() - antes}")
    toca("Foto compartida. Lucía", exacto=False); espera_color(MAGENTA, 40); desliza(); espera_color(VERDE, 40); toca("Cerrar"); toca("Tapar las fotos")
    return f"por días y con autor y hora; con todas a la vista se pasan sin tapar; el doble toque amplía y reduce"

# --- subir ---
def comprueba_subida(antes):
    fin = time.time() + 40
    while ctl("estado", email=MAIL)["fotosSuyas"] <= antes:
        if time.time() > fin: raise Fallo(f"la foto no llega al servidor. En pantalla: {textos()}")
        time.sleep(1)
    if hay("Hacer foto"): foto("12b-subida")   # la foto propia, antes de que la otra persona la acepte
    exige(not hay("Esperando (", exacto=False), "quien sube la foto tiene que esperar a la otra persona")
    f = ctl("confirma")["fotos"][-1]
    exige(f["jpg"], "la otra persona no puede abrir la foto"); exige(not f["enClaro"], "la foto llega al servidor sin cifrar")
    exige(0 < f["mini"] < 200 * 1024, f"la miniatura no llega o la otra persona no puede abrirla: {f}")
    return f"cifrada en el servidor, con miniatura ({f['mini']//1024} KB), y la otra persona la abre ({f['bytes']//1024} KB)"
def elige_de_galeria(cuantas=1):
    toca("Galería"); time.sleep(5); foto("12-galeria" if cuantas == 1 else f"12c-galeria-{cuantas}")
    c = {tuple(caja(n)): n for n in nodos() if re.search(r"(Photo|Foto) (taken|tomada|hecha|capturada)|verde|Media item", (n.get("content-desc") or "") + (n.get("text") or ""), re.I)}
    c = list(c.values()); exige(len(c) >= cuantas, f"no encuentro {cuantas} fotos en el selector: {textos()}")
    if cuantas > 1 and "documentsui" in delante():     # el selector antiguo: pulsación larga para marcar más de una
        x1, y1, x2, y2 = caja(c[0]); x, y = (x1+x2)//2, (y1+y2)//2; sh(f"input swipe {x} {y} {x} {y} 900"); time.sleep(1.2)
    else: pulsa(c[0])
    for n in c[1:cuantas]: pulsa(n)
    time.sleep(2)
    if PKG not in delante() or not hay("Hacer foto"):
        if cuantas > 1: foto(f"12d-elegidas-{cuantas}")
        ns = nodos(); rotulo = lambda n: (n.get("text") or n.get("content-desc") or "").strip()
        # en el selector antiguo la flecha de atrás se llama «Listo» y deshace la selección: primero, «Abrir»
        b = next((n for r in ("open|abrir|add|añadir|agregar|select|seleccionar", "done|listo|hecho") for n in ns if re.match(rf"({r})( \(?\d+\)?)?$", rotulo(n), re.I)), None)
        exige(b, f"no encuentro cómo terminar en el selector: {textos()}"); pulsa(b)
def galeria():
    antes = ctl("estado", email=MAIL)["fotosSuyas"]; elige_de_galeria()
    busca("Hacer foto"); r = comprueba_subida(antes)
    time.sleep(4); toca(TAPADA + "Tú", exacto=False)
    if not hay("Ver foto"): busca("Ver foto")
    propia = not hay("Denunciar"); toca("Ver foto"); time.sleep(3)
    v, m = color(VERDE), color(MAGENTA); toca("Cerrar")
    exige(v > 40 or m > 40, "la foto subida no se ve"); exige(not (v > 40) or propia, "ofrece denunciar una foto propia")
    return r
def suyas(minimo, espera=60):
    fin = time.time() + espera
    while (n := ctl("estado", email=MAIL)["fotosSuyas"]) < minimo:
        if time.time() > fin: raise Fallo(f"llegan {n} fotos y se esperaban {minimo}. En pantalla: {textos()}")
        time.sleep(1)
    time.sleep(3); n = ctl("estado", email=MAIL)["fotosSuyas"]; exige(n == minimo, f"se suben fotos de más: {n} en vez de {minimo}")
def varias():
    antes = ctl("estado", email=MAIL)["fotosSuyas"]; elige_de_galeria(3); suyas(antes + 3); busca("Hacer foto"); foto("16b-tres-subidas")
    red(False)
    try: elige_de_galeria(2); busca("2 fotos sin subir.", exacto=False, espera=60); foto("16c-sin-subir")
    finally: red(True)
    toca("Reintentar"); suyas(antes + 5); exige(not hay("sin subir", exacto=False), "sigue diciendo que faltan fotos")
    f = ctl("confirma")["fotos"][-5:]; exige(all(x["jpg"] and x["mini"] and not x["enClaro"] for x in f), f"alguna no se puede abrir: {f}")
    return "tres de una vez; con dos sin conexión, «Reintentar» sube solo esas"
TAREA = f"cmd jobscheduler run -f {PKG} 1"      # la que pregunta si hay algo nuevo: se lanza sin esperar la media hora
def aviso(): return next((b for b in re.split(r"(?=NotificationRecord\()", sh("dumpsys notification --noredact")) if re.match(rf"NotificationRecord\([^:]*: pkg={re.escape(PKG)} ", b)), None)   # solo los puestos: detrás va el historial
def espera_aviso(espera=25):
    fin = time.time() + espera
    while not (a := aviso()):
        if time.time() > fin: return None
        time.sleep(1)
    return a
def espera_sin_aviso(espera=15):
    """Al abrir la app el aviso se quita, pero el sistema tarda un momento en hacerlo."""
    fin = time.time() + espera
    while (a := aviso()):
        if time.time() > fin:
            donde = [l.strip() for l in sh("dumpsys notification --noredact").splitlines() if l.strip().endswith("List:") or f"pkg={PKG}" in l]
            raise Fallo(f"el aviso sigue ahí tras abrir la app · {donde} · {a[:600]}")
        time.sleep(1)
def a_los_grupos():
    if not hay("Nuevo grupo"): sh("input keyevent 4")
    busca("Nuevo grupo")
def avisos():
    a_los_grupos(); toca("Más opciones"); toca("Avisos"); busca("Solo dice «Hay novedades»", exacto=False); foto("24a-avisos"); toca("Activar"); time.sleep(2)
    if API >= 33:
        b = next((n for n in nodos() if (n.get("text") or "").strip().lower() in ("allow", "permitir")), None)
        exige(b, f"Android no pide permiso: {textos()}"); pulsa(b)
    fin = time.time() + 20
    while ctl("estado", email=MAIL)["llaves"] != 1: exige(time.time() < fin, f"no se activan: {textos()}"); time.sleep(1)
    time.sleep(6); exige(not hay("Novedades"), "marca novedades sin haberlas")
    ctl("novedad"); time.sleep(8); exige(hay("Novedades"), f"la lista no marca el grupo: {textos()}"); foto("24b-lista-novedades")
    sh("input keyevent 3"); time.sleep(3); sh(TAREA); time.sleep(8); exige(not aviso(), "avisa de algo que ya se vio con la app abierta")
    ctl("novedad"); r = sh(TAREA); a = espera_aviso(); exige(a, f"no llega el aviso ({r})")
    exige("Hay novedades" in a and not re.search("Lucía|Escapadas|Marta", a), f"el aviso dice de más: {a[:900]}")
    sh("cmd statusbar expand-notifications"); time.sleep(3); foto("24c-aviso"); toca("Hay novedades"); busca("Nuevo grupo", espera=40)
    espera_sin_aviso()
    toca("Escapadas"); busca("Hacer foto"); time.sleep(5); sh("input keyevent 4"); busca("Nuevo grupo"); time.sleep(6); exige(not hay("Novedades"), "el grupo sigue marcado tras abrirlo")
    # con la app cerrada del todo por el sistema también llega
    sh("input keyevent 3"); time.sleep(3); ctl("novedad"); sh(f"am kill {PKG}"); time.sleep(2); sh(TAREA); exige(espera_aviso(), "con la app cerrada no llega")
    abre(); busca("Nuevo grupo"); espera_sin_aviso()
    toca("Más opciones"); toca("Avisos"); toca("Desactivar"); time.sleep(4)
    exige(ctl("estado", email=MAIL)["llaves"] == 0, "la llave sigue en el servidor al desactivarlos")
    ctl("novedad"); sh("input keyevent 3"); time.sleep(3); r = sh(TAREA + " 2>&1"); time.sleep(8); exige(not aviso(), f"avisa después de desactivarlos ({r})")
    abre(); return "llega con la app en segundo plano y cerrada, no dice nada más, y al desactivarlos se acaba"
def version_nueva():
    aviso_v = "Hay una versión nueva de Bóveda"; exige(not hay(aviso_v), "avisa de una versión más vieja")
    ctl("publica", version="9.9.9"); sh(f"am force-stop {PKG}"); abre()
    try:
        busca(aviso_v, espera=40); foto("24d-version-nueva"); toca("Descargar"); time.sleep(6)
        d = delante(); exige(PKG not in d, f"no abre el navegador: {d}")
        # Chrome puede enseñar antes su bienvenida y perder la dirección: vale con lo que pidió la app
        pedido = sh("logcat -d -b all | grep 'START u0' | grep android.intent.action.VIEW | tail -3")
        exige("github.com" in pedido + sh("dumpsys activity activities"), f"no abre la página de descarga: {pedido[-300:]}")
        if hay("Chrome"): sh("input keyevent 4"); time.sleep(1)   # Android 8 pregunta antes con qué navegador
        sh("input keyevent 3"); time.sleep(2); abre(); busca(aviso_v)
    finally: ctl("publica", version="0.1.0")
    sh(f"am force-stop {PKG}"); abre(); busca("Nuevo grupo", espera=40); time.sleep(6)
    exige(not hay(aviso_v), "el aviso sigue ahí sin versión nueva"); return "solo avisa si es más nueva, y el botón abre la página de descarga"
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
    exige(h, f"no encuentro «Listo»: {textos()}"); pulsa(h); busca("Hacer foto"); return comprueba_subida(antes)

# --- denunciar ---
def denunciar():
    toca(TAPADA + "Tú", exacto=False); busca("Ver foto"); exige(not hay("Denunciar"), "ofrece denunciar una foto propia"); toca("Cerrar")
    toca(TAPADA + "Lucía", exacto=False); busca("Ver foto")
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
        foto("17-bloqueada"); toca("Desbloquear"); time.sleep(2); teclea("1234"); sh("input keyevent 66"); busca("Hacer foto"); busca(TAPADA, exacto=False)
        exige(color(MAGENTA) == 0 and color(VERDE) == 0, "al desbloquear las fotos salen a la vista")
        return "con PIN; al volver las fotos siguen tapadas"
    finally: sh("locksettings clear --old 1234")

# --- sin conexión, borrar una foto ---
def sin_servidor():
    sh("input keyevent 4"); toca("Escapadas"); busca(TAPADA, exacto=False)     # así no queda ninguna foto ya descargada
    red(False)
    try:
        time.sleep(5); exige(hay(TAPADA, exacto=False), f"sin conexión pierde la pantalla: {textos()}")
        toca(TAPADA + "Lucía", exacto=False, n=1); toca("Ver foto"); busca("No se pudo cargar la foto", exacto=False, espera=40); foto("17b-sin-conexion"); toca("Cerrar")
    finally: red(True)
    time.sleep(6); exige(hay("Hacer foto"), "no se recupera al volver la conexión")
def red(on):
    sh(f"svc wifi {'enable' if on else 'disable'}"); sh(f"svc data {'enable' if on else 'disable'}"); time.sleep(8 if on else 2)
def deshacer():
    toca(TAPADA, exacto=False); toca("Borrar esta foto"); busca("Deshacer"); foto("18-deshacer"); toca("Deshacer"); busca("Borrado cancelado.")

# --- contraseña, móvil nuevo y borrar la cuenta ---
def contrasena():
    sh("input keyevent 4"); busca("Nuevo grupo"); cierra_sesion()
    toca("Ya tengo cuenta"); escribe("Correo", MAIL); toca("Olvidé mi contraseña"); busca("Restablece tu contraseña")
    c = ctl("correo", para=MAIL, n=2); escribe("Código", c["codigo"]); escribe("Contraseña nueva", CLAVE2); foto("19-contrasena"); toca("Cambiar contraseña")
    busca("Contraseña cambiada. Ya puedes iniciar sesión."); al_inicio(); entra(CLAVE); busca("Correo o contraseña incorrectos.")
    al_inicio(); entra(CLAVE2); busca("Acepto"); toca("Acepto"); toca("Escapadas"); busca(TAPADA, exacto=False)
    return "asunto del correo: " + c["asunto"] + "; la anterior ya no entra"
def al_inicio():
    for _ in range(3):
        if hay("Crear cuenta con correo"): return
        sh("input keyevent 4"); time.sleep(1)
def entra_como_nuevo(clave):
    """Abre la app sin datos. True si entra sola, porque los servicios de Google aún tenían la llave de la sesión."""
    llaves = ctl("estado", email=MAIL)["restaurar"]; abre()
    for _ in range(30):
        if hay("Ya tengo cuenta") or hay("Recupera el acceso"): break
        time.sleep(1)
    sola = hay("Recupera el acceso"); print("llaves de sesión en el servidor:", llaves, "| entra sola:", sola, flush=True)
    if not sola: entra(clave); toca("Acepto")
    return sola
def movil_nuevo():
    sh(f"pm clear {PKG}")
    if API >= 33: sh(f"cmd locale set-app-locales {PKG} --user 0 --locales es-ES")
    sola = entra_como_nuevo(CLAVE2)
    busca("Recupera el acceso"); foto("20-recuperar")
    escribe("Código de recuperación", "AAAAAAAAAAAAAAAAAAAAAA=="); toca("Recuperar"); busca("Ese código de recuperación no corresponde a esta cuenta.")
    reescribe("AAAAAAAAAAAAAAAAAAAAAA==", recuperacion["codigo"]); toca("Recuperar"); toca("Escapadas"); busca(TAPADA, exacto=False)
    muestra(); espera_color(VERDE, 1); foto("21-recuperadas")
    for _ in range(4):                                     # la magenta es de un día anterior: queda más abajo
        if color(MAGENTA) >= 1: break
        sh("input swipe 540 1300 540 800 500"); time.sleep(2)
    espera_color(MAGENTA, 1); foto("21b-recuperadas-abajo")
    return f"con el código vuelven el grupo y las fotos; con uno falso, no. Entra sola con la llave de Google: {'sí' if sola else 'no'}"
def borrar_cuenta():
    antes = ctl("estado", email=MAIL)
    sh("input keyevent 4"); busca("Nuevo grupo"); toca("Más opciones"); toca("Eliminar mi cuenta"); busca("Eliminar tu cuenta"); foto("22-eliminar")
    toca("Cancelar"); exige(ctl("estado", email=MAIL)["existe"], "cancelar borra la cuenta")
    toca("Más opciones"); toca("Eliminar mi cuenta"); toca("Eliminar"); busca("Crear cuenta con correo"); foto("23-eliminada")
    d = ctl("estado", email=MAIL)
    exige(not d["existe"] and d["fotosSuyas"] == 0 and d["integrantes"] == 1 and d["archivos"] == d["fotos"] + d["miniaturas"], f"quedan restos: {d}")
    entra(CLAVE2); busca("Correo o contraseña incorrectos.")
    return f"borradas la cuenta y sus {antes['fotosSuyas']} fotos, también los archivos; lo de la otra persona sigue"
# --- plegables, tabletas y girar: Google Play exige desde abril de 2027 llenar la pantalla y no perder lo que está a medias ---
PANTALLAS = {"plegado": ("1080x1728", 420), "abierto-1a1": ("2076x2076", 390), "abierto-4a3": ("2208x1656", 380), "apaisado": ("1920x1080", 420)}
def con_pantallas(nombre, comprueba):
    """Pasa por cada pantalla sin cerrar la app (cambian el tamaño y la densidad, como al abrir un plegable)."""
    mal = []
    try:
        for p, (medida, dpi) in PANTALLAS.items():
            sh(f"wm size {medida}; wm density {dpi}"); time.sleep(4); foto(f"p-{nombre}-{p}")
            ancho, alto = map(int, medida.split("x"))
            cajas = [caja(n) for n in nodos() if n.get("package") == PKG]
            barra = 48 * dpi / 160 if ancho > alto else 0   # en apaisado, la barra de botones de un teléfono va a un lado
            if not cajas or max(c[2] for c in cajas) - min(c[0] for c in cajas) < ancho * .97 - barra: mal.append(f"{p}: no llena el ancho")
            m = comprueba()
            if m: mal.append(f"{p}: {m}")
    finally: sh("wm size reset; wm density reset"); time.sleep(4)
    exige(not mal, "; ".join(mal))
def plegable_grupo():
    con_pantallas("grupo", lambda: "" if hay("Hacer foto") and hay("Escapadas") else f"se pierde el grupo o el botón: {textos()}")
    toca(TAPADA, exacto=False); busca("Ver foto")
    con_pantallas("visor", lambda: "" if hay("Ver foto") and hay("Cerrar") else f"se pierde el visor: {textos()}")
    toca("Cerrar")
def plegable_registro():
    al_inicio(); con_pantallas("bienvenida", lambda: "" if hay("Crear cuenta con correo") and hay("Ya tengo cuenta") else f"faltan botones: {textos()}")
    toca("Crear cuenta con correo"); escribe("Correo", "a-medias@example.com")
    teclado_fuera()
    con_pantallas("registro", lambda: "" if hay("a-medias@example.com") else f"se pierde lo escrito: {textos()}")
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
    if hay("Ya lo tengo guardado"): recuperacion["codigo"] = codigo_en_pantalla(NUEVO); toca("Ya lo tengo guardado"); return True
    recuperacion["codigo"] = codigo_en_pantalla(B64); x = caja(busca("Lo guardé en un lugar seguro"))
    sh(f"input tap {x[0]-50} {(x[1]+x[3])//2}"); time.sleep(.5); toca("Continuar"); return True
def vieja_entra():
    escribe("Código", ctl("correo", para=MAIL)["codigo"]); toca("Verificar"); s = guarda_codigo(); busca("Nuevo grupo")
    return f"versión {version()}; enseña el código de recuperación: {'sí' if s else 'no'}; copia en el servidor: {'sí' if ctl('estado', email=MAIL)['copia'] else 'no'}"
def vieja_foto():
    crea_grupo_viejo(); toca("Toca para ver"); espera_color(MAGENTA, 40); foto("a1-antes"); toca("Cerrar")
def instala_encima():
    s = subprocess.run(["adb", "install", "-r", "/tmp/apks/prueba.apk"], capture_output=True, text=True, timeout=180)
    exige("Success" in s.stdout, s.stdout + s.stderr); abre(); return "queda la " + version()
def conserva():
    exige(not hay("Crear cuenta con correo"), "la sesión se pierde"); toca("Acepto"); s = guarda_codigo(); toca("Escapadas")
    toca(TAPADA, exacto=False); toca("Ver foto"); v = espera_color(MAGENTA, 40); foto("a2-despues"); toca("Cerrar")
    exige(ctl("estado", email=MAIL)["copia"], "sigue sin copia de recuperación en el servidor")
    return f"sesión, clave y foto siguen ({v} % de la pantalla); pide guardar un código nuevo: {'sí' if s else 'no'}"
def recupera_tras_actualizar():
    # La 0.20.1 a veces sube la copia y no llega a enseñar el código: quien se quedó sin él pide otro desde el menú.
    nuevo = "codigo" not in recuperacion
    if nuevo:
        sh("input keyevent 4"); busca("Nuevo grupo"); toca("Más opciones"); toca("Nuevo código de recuperación"); time.sleep(1); toca("Continuar")
        busca("Guarda tu código de recuperación"); recuperacion["codigo"] = codigo_en_pantalla(NUEVO); toca("Ya lo tengo guardado"); busca("Nuevo grupo")
    sh(f"pm clear {PKG}"); sh(f"cmd locale set-app-locales {PKG} --user 0 --locales es-ES"); entra_como_nuevo(CLAVE)
    busca("Recupera el acceso"); escribe("Código de recuperación", recuperacion["codigo"]); toca("Recuperar"); toca("Escapadas")
    toca(TAPADA, exacto=False); toca("Ver foto"); espera_color(MAGENTA, 40)
    return "con un código nuevo, pedido desde el menú" if nuevo else "con el código que enseñó la 0.20.1"
if len(sys.argv) > 2 and sys.argv[2] == "actualizar":
    paso("0.20.1: bienvenida", bienvenida, critico=True)
    paso("0.20.1: registro", registro, critico=True)
    paso("0.20.1: código por correo", vieja_entra, critico=True)
    paso("0.20.1: grupo con una foto", vieja_foto, critico=True)
    paso("Instalar la nueva encima", instala_encima, critico=True)
    paso("Conserva sesión, clave y foto", conserva)
    paso("Recuperar la cuenta después en otro móvil", recupera_tras_actualizar)
    sys.exit(cierre())

# --- recuperar la sesión con la llave que guardan los servicios de Google: solo con la imagen que lleva Google Play ---
def espera_llaves(n):
    for _ in range(120):          # la app insiste a los 20 s y al minuto si los servicios de Google fallan
        if (v := ctl("estado", email=MAIL)["restaurar"]) == n: return
        time.sleep(1)
    raise Fallo(f"llaves en el servidor: {v}, se esperaban {n}. Registro: {sh('logcat -d -s RestoreKey | tail -5')}")
def olvida_la_app():
    """Como un móvil nuevo: la app sin datos y la llave en los servicios de Google. «pm clear» se llevaría también la llave."""
    sh(f"am force-stop {PKG}"); r = sh(f"run-as {PKG} rm -r shared_prefs && echo hecho"); exige("hecho" in r, r)
def llave_se_crea():
    espera_llaves(1); return "servicios de Google " + re.search(r"versionName=(\S+)", sh("dumpsys package com.google.android.gms")).group(1)
def llave_abre():
    olvida_la_app(); abre(); busca("Recupera el acceso", espera=40); foto("30-sesion-recuperada")
    exige(not hay("Nuevo grupo"), "entra sin pedir el código de recuperación")
    escribe("Código de recuperación", recuperacion["codigo"]); toca("Recuperar"); busca("Nuevo grupo")
    return "sin escribir correo ni contraseña; el código de recuperación se sigue pidiendo"
def llave_se_borra():
    cierra_sesion(); espera_llaves(0); olvida_la_app(); abre(); busca("Ya tengo cuenta", espera=40)
if len(sys.argv) > 2 and sys.argv[2] == "llave":
    paso("Abre y sale la bienvenida", bienvenida, critico=True)
    paso("Registro con correo", registro, critico=True)
    paso("Código por correo", lambda: (escribe("Código", ctl("correo", para=MAIL)["codigo"]), toca("Verificar"), toca("Acepto"), None)[-1], critico=True)
    paso("Código de recuperación", lambda: exige(guarda_codigo(), "no sale"), critico=True)
    paso("La app crea la llave de la sesión", llave_se_crea, critico=True)
    paso("Móvil nuevo con la llave: entra sola", llave_abre)
    paso("Cerrar sesión borra la llave", llave_se_borra)
    print(sh("logcat -d -s RestoreKey | tail -20")); sys.exit(cierre())

# --- capturas de plegable para la ficha de Play: 10:16 plegado, 1:1 y 4:3 abierto; en español y en inglés ---
def textos_de(idioma):
    r = ET.parse(os.path.join(os.path.dirname(os.path.abspath(__file__)), f"../../android/app/src/main/res/values-{idioma}/strings.xml")).getroot()
    return {s.get("name"): (s.text or "").replace("\\'", "'") for s in r.iter("string")}
def demo(c): sh("am broadcast -a com.android.systemui.demo -e command " + c)
def barra_limpia():
    demo("enter"); demo("clock -e hhmm " + sh("date +%H%M")); demo("battery -e level 80 -e plugged false"); demo("notifications -e visible false")
    demo("network -e wifi show -e level 4 -e fully true"); demo("network -e mobile hide")
def album():
    nuevo_grupo(); busca("¿Con quién lo compartes?"); toca("Enseñar QR o código"); busca("Añadir a alguien")
    ctl("entra", codigo=codigo_en_pantalla(r"[0-9A-Z]{24}")); al_grupo(); busca(NUEVA + "Lucía", exacto=False)
    exige(ctl("album", carpeta="/tmp/fotos", email=MAIL)["fotos"] >= 9, "faltan fotos de ejemplo")
    sh("settings put global sysui_demo_allowed 1"); sh("settings put system time_12_24 24")
    sh("pm disable-user --user 0 com.google.android.apps.nexuslauncher")      # sin la barra de aplicaciones de Google debajo
def tienda(idioma, region):
    t = textos_de(idioma)
    sh(f"am force-stop {PKG}"); sh(f"cmd locale set-app-locales {PKG} --user 0 --locales {region}"); abre()
    toca("Escapadas"); toca(t["photos_uncover"]); toca(t["photos_show_all"]); time.sleep(6)
    try:
        for escena in ("grupo", "foto"):
            if escena == "foto": toca(t["viewer_photo_desc"], exacto=False, n=1); time.sleep(3)
            for p in ("plegado", "abierto-1a1", "abierto-4a3"):
                medida, dpi = PANTALLAS[p]; sh(f"wm size {medida}; wm density {dpi}"); time.sleep(5); barra_limpia(); foto(f"tienda-{idioma}-{escena}-{p}")
            sh("wm size reset; wm density reset"); time.sleep(4)
    finally: sh("wm size reset; wm density reset"); demo("exit")
# --- capturas de teléfono para la ficha: 1080x1920 (9:16), el tamaño del propio emulador ---
GRUPOS = {"es": ["Escapadas", "Familia", "Los del viernes"], "en": ["Weekend trips", "Family", "Friday crew"]}
def idioma_app(region): sh(f"am force-stop {PKG}"); sh(f"cmd locale set-app-locales {PKG} --user 0 --locales {region}"); abre()
def de_telefono(idioma, escena): barra_limpia(); time.sleep(1); foto(f"tienda-{idioma}-telefono-{escena}")
def bienvenidas():
    sh("settings put global sysui_demo_allowed 1"); sh("settings put system time_12_24 24")
    for idioma, region in (("en", "en-GB"), ("es", "es-ES")):
        idioma_app(region); busca(textos_de(idioma)["create_with_email"], espera=60); de_telefono(idioma, "bienvenida")
    demo("exit")
def mas_grupos():
    sh(f"am force-stop {PKG}"); abre(); busca("Escapadas")
    for nombre in GRUPOS["es"][1:]:
        otro["codigo"] = ctl("grupo", nombre=nombre)["codigo"]
        abre_enlace(); toca("Entrar", espera=40); busca("Hacer foto"); busca(nombre); sh("input keyevent 4"); busca("Nuevo grupo")
def telefono(idioma, region):
    t, g = textos_de(idioma), GRUPOS[idioma]
    ctl("presenta", nombres="|".join(g)); idioma_app(region); busca(g[0])
    try:
        toca(g[0]); busca(t["take_photo"]); time.sleep(3); de_telefono(idioma, "grupo-tapado")
        toca(t["tile_covered"] + ". ", exacto=False); busca(t["viewer_show"]); de_telefono(idioma, "foto-tapada"); toca(t["close"])
        toca(t["photos_uncover"]); toca(t["photos_show_all"]); time.sleep(6); de_telefono(idioma, "grupo")
        toca(t["viewer_photo_desc"], exacto=False); time.sleep(4); de_telefono(idioma, "foto"); toca(t["close"])
        toca(t["menu_more"]); toca(t["invite"]); busca(t["invite_sheet_title"]); time.sleep(2); de_telefono(idioma, "invitar")
        sh("input keyevent 4"); time.sleep(1); sh("input keyevent 4"); busca(t["new_group"]); de_telefono(idioma, "grupos")
    finally: demo("exit")
# Tabletas: Play las pide también en 16:9 o 9:16. La de 7 pulgadas, de pie (600 dp de ancho); la de 10, tumbada (1280 dp).
TABLETAS = {"tableta7": ("1080x1920", 288), "tableta10": ("2560x1440", 320)}
def tableta(cual, idioma, region):
    t, g = textos_de(idioma), GRUPOS[idioma]; medida, dpi = TABLETAS[cual]
    def saca(escena): barra_limpia(); time.sleep(1); foto(f"tienda-{idioma}-{cual}-{escena}")
    sh(f"am force-stop {PKG}"); sh(f"wm size {medida}; wm density {dpi}"); time.sleep(5)
    try:
        ctl("presenta", nombres="|".join(g)); idioma_app(region); busca(g[0]); time.sleep(2); saca("grupos")
        toca(g[0]); toca(t["photos_uncover"]); toca(t["photos_show_all"]); time.sleep(6); saca("grupo")
        toca(t["viewer_photo_desc"], exacto=False); time.sleep(4); saca("foto"); toca(t["close"])
        toca(t["menu_more"]); toca(t["invite"]); busca(t["invite_sheet_title"]); time.sleep(2); saca("invitar")
    finally: sh(f"am force-stop {PKG}"); sh("wm size reset; wm density reset"); time.sleep(4); demo("exit")
if len(sys.argv) > 2 and sys.argv[2] == "capturas":
    paso("Bienvenida en los dos idiomas", bienvenidas)
    paso("Abre y sale la bienvenida", bienvenida, critico=True)
    paso("Registro con correo", registro, critico=True)
    paso("Código por correo", lambda: (escribe("Código", ctl("correo", para=MAIL)["codigo"]), toca("Verificar"), toca("Acepto"), None)[-1], critico=True)
    paso("Código de recuperación", lambda: exige(guarda_codigo(), "no sale"), critico=True)
    paso("Grupo con fotos de ejemplo", album, critico=True)
    paso("Capturas en español", lambda: tienda("es", "es-ES"))
    paso("Capturas en inglés", lambda: tienda("en", "en-GB"))
    idioma_app("es-ES")
    paso("Dos grupos más", mas_grupos)
    paso("Capturas de teléfono en español", lambda: telefono("es", "es-ES"))
    paso("Capturas de teléfono en inglés", lambda: telefono("en", "en-GB"))
    for cual in TABLETAS:
        for idioma, region in (("es", "es-ES"), ("en", "en-GB")): paso(f"Capturas de {cual} ({idioma})", lambda: tableta(cual, idioma, region))
    sys.exit(cierre())

# Android 8 no deja elegir idioma por app: ahí todo el sistema va en español (ver recorrido.sh).
paso("Abre y sale la bienvenida", bienvenida, critico=True)
paso("Registro con correo", registro, critico=True)
paso("Código equivocado: lo rechaza", codigo_malo)
paso("Código reenviado por correo: entra", codigo_bueno, critico=True)
paso("Términos: enlace y aceptar", terminos, critico=True)
paso("Código de recuperación", codigo_recuperacion, critico=True)
paso("Crear un grupo y guardar una foto sin nadie más", grupo_solo); al_grupo()
paso("Invitar con enlace, QR y código", invita, critico=True)
paso("Foto tapada hasta pulsar «Ver foto»", tapada); al_grupo()
paso("Mostrar todas, taparlas y volver al grupo", mostrar_todas); al_grupo()
paso("Lo nuevo arriba, miniaturas y pasar de una foto a otra", orden_y_miniaturas); al_grupo()
paso("Subir una foto de la galería", galeria); al_grupo()
paso("Hacer una foto con la cámara", camara); al_grupo()
paso("Denunciar una foto", denunciar); al_grupo()
paso("Borrar una foto y deshacer", deshacer); al_grupo()
paso("Quedarse sin conexión y volver", sin_servidor); al_grupo()
paso("Código equivocado y mensaje entero pegado", pega_mensaje)
paso("Entrar en un grupo con el enlace", entra_con_enlace); al_grupo()
paso("Bloqueo al volver a la app", bloqueo); al_grupo()
paso("Subir varias a la vez y reintentar sin conexión", varias); al_grupo()
paso("Avisos sin contenido", avisos); al_grupo()
paso("Plegable, tableta y girar: el grupo y el visor", plegable_grupo); al_grupo()
paso("Aviso de versión nueva sin Google Play", version_nueva); al_grupo()
print("memoria:", re.sub(r"\s+", " ", sh(f"dumpsys meminfo {PKG} | grep -E 'TOTAL PSS|TOTAL RSS|TOTAL ' | head -1")))
paso("Cambiar la contraseña por correo", contrasena)
paso("Móvil nuevo: recuperar la cuenta con el código", movil_nuevo)
paso("Eliminar la cuenta", borrar_cuenta)
paso("Plegable, tableta y girar: un formulario a medias", plegable_registro)
if API >= 33: paso("En inglés", ingles)
sys.exit(cierre())
