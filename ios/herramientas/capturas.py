"""Escribe las capturas de la prueba en el registro del trabajo, en pequeño (base64), para verlas sin bajar nada."""
import base64, pathlib, subprocess, sys
for f in sorted(pathlib.Path(sys.argv[1]).glob("*.png")):
    subprocess.run(["sips", "-Z", "860", "-s", "format", "jpeg", "-s", "formatOptions", "45", f, "--out", "/tmp/c.jpg"], check=True, stdout=subprocess.DEVNULL)
    print(f"@@IMG {f.stem.replace(' ', '_')} {base64.b64encode(pathlib.Path('/tmp/c.jpg').read_bytes()).decode()}")
