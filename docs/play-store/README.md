# Ficha de Google Play (Bóveda / Our Vault)

- `icon-512.png`: icono de la ficha (512×512 px, PNG, sin esquinas redondeadas: Play aplica la máscara).
- (El original editable `icon-512.svg` se retiró: el icono nuevo es un PNG.)
- `feature-es.png` y `feature-en.png`: gráfico de funciones (1024×500 px) en español e inglés; sus `.svg` son los originales
  (usan `icon-512.svg`). Se suben en Fichas de Play Store → Editar ficha → Recursos visuales → Gráfico de funciones.
- `ficha-es-ES.md` y `ficha-en-GB.md`: nombre, descripción breve y completa, dentro de los límites de Play
  (30, 80 y 4000 caracteres). Hablan de denunciar y bloquear, que llegan con la 0.23.0: no las subas a Play
  antes de publicar esa versión.
- `telefono/`: capturas de teléfono (1080×1920 px) de la 0.30.0, en español e inglés, numeradas en el orden de la ficha.
  Las saca el modo `capturas` de `tools/prueba-android`.
- `tableta/`: lo mismo para tabletas de 7 pulgadas (1080×1920 px) y de 10 (2560×1440 px).

Dónde se suben: Play Console → Crecimiento → Presencia en la tienda → Ficha principal de la tienda
(icono de la aplicación, nombre y descripciones). El inglés se añade como idioma adicional en
«Traducciones».
