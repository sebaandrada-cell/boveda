"""Escribe en el registro del trabajo lo que ha pasado, con las capturas en pequeño (base64), para verlas sin bajar nada."""
import base64, io, pathlib, sys
from PIL import Image
d = pathlib.Path(sys.argv[1])
for n in ("publicada.txt", "recorrido.txt", "caidas.txt"):
    if (d/n).exists(): print(f"== {n}\n{(d/n).read_text()[-12000:]}")
for f in sorted(d.glob("*.png")):
    i = Image.open(f).convert("RGB")
    if f.stem.startswith("tienda-"):                 # las de la ficha de Play, a tamaño real y por trozos
        b = io.BytesIO(); i.save(b, "JPEG", quality=93); t = base64.b64encode(b.getvalue()).decode()
        for k in range(0, len(t), 60000): print(f"@@TIENDA {f.stem} {t[k:k+60000]}")
        continue
    i.thumbnail((440, 960)); b = io.BytesIO(); i.save(b, "JPEG", quality=62)
    print(f"@@IMG {f.stem} {base64.b64encode(b.getvalue()).decode()}")
