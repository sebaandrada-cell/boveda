"""Escribe en el registro del trabajo lo que ha pasado, con las capturas en pequeño (base64), para verlas sin bajar nada."""
import base64, io, pathlib, sys
from PIL import Image
d = pathlib.Path(sys.argv[1])
for n in ("publicada.txt", "recorrido.txt", "caidas.txt"):
    if (d/n).exists(): print(f"== {n}\n{(d/n).read_text()[-12000:]}")
for f in sorted(d.glob("*.png")):
    i = Image.open(f).convert("RGB"); i.thumbnail((440, 960)); b = io.BytesIO(); i.save(b, "JPEG", quality=62)
    print(f"@@IMG {f.stem} {base64.b64encode(b.getvalue()).decode()}")
