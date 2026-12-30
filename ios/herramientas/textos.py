"""Genera los textos de la app iOS a partir de los de Android, para que las dos digan lo mismo.

Lo lanza XcodeGen antes de crear el proyecto (ver project.yml). Escribe AppParejas/Textos/{es,en}.lproj, que no se
versionan. Lo que en iOS es distinto está en textos-ios.json y manda sobre lo de Android.
Falla si el código usa un texto que no existe en los dos idiomas."""
import json, pathlib, re, sys
import xml.etree.ElementTree as ET

IOS = pathlib.Path(__file__).resolve().parent.parent
RES = IOS.parent / "android/app/src/main/res"
PROPIOS = json.loads((IOS / "herramientas/textos-ios.json").read_text("utf-8"))

def limpia(t):
    """De la escritura de strings.xml a texto normal, con los huecos de iOS (%1$s -> %1$@, %1$d -> %1$ld)."""
    t = re.sub(r"\\n", "\n", t or "")
    t = re.sub(r"\\(['\"@?\\])", r"\1", t)
    return re.sub(r"%(\d\$)?d", r"%\1ld", re.sub(r"%(\d\$)?s", r"%\1@", t))

def textos(idioma):
    out = {}
    for e in ET.parse(RES / f"values-{idioma}/strings.xml").getroot():
        if e.tag == "string": out[e.get("name")] = limpia("".join(e.itertext()))
        elif e.tag == "plurals":
            for i in e: out[f"{e.get('name')}_{i.get('quantity')}"] = limpia("".join(i.itertext()))
    out.update({k: v[idioma] for k, v in PROPIOS["textos"].items()})
    return out

def escribe(ruta, pares):
    q = lambda s: '"' + s.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n") + '"'
    ruta.parent.mkdir(parents=True, exist_ok=True)
    ruta.write_text("".join(f"{q(k)} = {q(v)};\n" for k, v in sorted(pares.items())), "utf-8")

usados = set()
for f in (IOS / "AppParejas").glob("*.swift"):
    t = f.read_text("utf-8")
    for dentro in re.findall(r'\bs\(([^()]*)', t) + re.findall(r'ForEach\(\[([^\]]*)', t): usados |= set(re.findall(r'"(\w+)"', dentro))
    for k in re.findall(r'\bplural\("(\w+)"', t): usados |= {k + "_one", k + "_other"}
for idioma in ("es", "en"):
    tabla = textos(idioma)
    if faltan := sorted(usados - tabla.keys()): sys.exit(f"textos.py: faltan en {idioma}: {', '.join(faltan)}")
    carpeta = IOS / f"AppParejas/Textos/{idioma}.lproj"
    escribe(carpeta / "Localizable.strings", tabla)
    escribe(carpeta / "InfoPlist.strings", {k: v[idioma] for k, v in PROPIOS["info"].items()})
print(f"textos.py: {len(usados)} textos usados, en español e inglés")
