#!/usr/bin/env bash
# Dentro del emulador: primero la versión publicada, sin red; después la copia de prueba contra el backend local.
cd "$(dirname "$0")"
adb root > /dev/null; adb wait-for-device
adb install -r /tmp/apks/publicada.apk > /dev/null
python3 publicada.py /tmp/apks/publicada.aab /tmp/apks/publicada.apk /tmp/salida 2>&1 | tee /tmp/salida/publicada.txt
a=${PIPESTATUS[0]}
adb uninstall com.boveda.app.apk > /dev/null
if [ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" -lt 33 ]; then   # sin idioma por app: todo el sistema en español
  adb shell "setprop persist.sys.locale es-ES; stop; sleep 2; start"; sleep 15; adb wait-for-device
  for _ in $(seq 60); do adb shell service check package | grep -q ': found' && adb shell pm path android > /dev/null 2>&1 && break; sleep 2; done; sleep 15
fi
adb shell input keyevent 82; adb shell wm dismiss-keyguard
adb shell mkdir -p /sdcard/Pictures; adb push /tmp/verde.jpg /sdcard/Pictures/verde.jpg > /dev/null
adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/verde.jpg > /dev/null
adb install -r /tmp/apks/prueba.apk
python3 prueba.py /tmp/salida 2>&1 | tee /tmp/salida/recorrido.txt
b=${PIPESTATUS[0]}
adb logcat -d -b crash > /tmp/salida/caidas.txt
exit $((a + b))
