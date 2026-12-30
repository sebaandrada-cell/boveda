#!/usr/bin/env bash
# Dentro del emulador. Con «actualizar», instala la versión anterior y encima la nueva. Si no, primero la versión publicada, sin red; después la copia de prueba contra el backend local.
cd "$(dirname "$0")"
adb root > /dev/null; adb wait-for-device
a=0; app=anterior
case "$1" in llave) app=llave;; capturas) app=prueba;; esac
if [ "$1" = completa ]; then app=prueba
adb install -r /tmp/apks/publicada.apk > /dev/null
python3 publicada.py /tmp/apks/publicada.aab /tmp/apks/publicada.apk /tmp/salida 2>&1 | tee /tmp/salida/publicada.txt
a=${PIPESTATUS[0]}
adb uninstall com.boveda.app.apk > /dev/null
fi
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -lt 33 ]; then   # sin idioma por app: todo el sistema en español
  adb shell "setprop persist.sys.locale es-ES; stop; sleep 2; start"; sleep 15; adb wait-for-device
  for _ in $(seq 60); do adb shell service check package | grep -q ': found' && adb shell pm path android > /dev/null 2>&1 && break; sleep 2; done; sleep 15
fi
adb shell input keyevent 82; adb shell wm dismiss-keyguard
adb shell mkdir -p /sdcard/Pictures
for f in verde verde2 verde3; do
  adb push /tmp/verde.jpg /sdcard/Pictures/$f.jpg > /dev/null
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/$f.jpg > /dev/null
done
adb install -r /tmp/apks/$app.apk
python3 prueba.py /tmp/salida "$1" 2>&1 | tee /tmp/salida/recorrido.txt
b=${PIPESTATUS[0]}
adb logcat -d -b crash > /tmp/salida/caidas.txt
exit $((a + b))
