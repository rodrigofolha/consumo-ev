#!/bin/bash
# Abre o app num celular virtual com dados de exemplo e tira fotos das telas principais.
set -u
APK=$1; DADOS=$2; P=br.dev.consumoev; A=$P/.MainActivity
mkdir -p fotos
foto() { sleep "${2:-2}"; adb exec-out screencap -p > "fotos/$1.png"; echo "foto $1"; }
toque() { adb shell input tap "$1" "$2"; }
adb root; sleep 3; adb wait-for-device
adb shell settings put global window_animation_scale 0
adb install -r "$APK"
adb logcat -c
adb shell am start -W -n $A; foto 1-primeira-vez 8
adb shell am force-stop $P
# dados de exemplo + conta de mentira (a leitura do carro vai falhar, e o app precisa lidar com isso)
D=/data/media/0/Android/data/$P/files/trips; adb shell mkdir -p $D; adb push "$DADOS/." $D/
U=$(adb shell stat -c %u /data/data/$P | tr -d '\r'); adb shell "chown -R $U:ext_data_rw $D; chmod -R 770 $D"
prefs() { echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>$2</map>" > /tmp/$1.xml; adb shell mkdir -p /data/data/$P/shared_prefs; adb push /tmp/$1.xml /data/data/$P/shared_prefs/$1.xml; }
prefs geely '<string name="email">teste@exemplo.com</string><string name="token">x</string><string name="userId">1</string><string name="vin">TESTE000000006063</string><string name="series">E22H-G</string><string name="region">NA</string><string name="certPem">x</string><string name="keyPkcs8">eA==</string>'
AGORA=$(($(date +%s)*1000)); VISTO=$((AGORA-720000))
prefs monitor "<boolean name=\"enabled\" value=\"true\" /><string name=\"lastParked\">{&quot;r&quot;:$AGORA,&quot;u&quot;:$VISTO,&quot;s&quot;:63,&quot;k&quot;:241,&quot;o&quot;:14699.9,&quot;la&quot;:-8.0396,&quot;lo&quot;:-34.9205,&quot;e&quot;:0}</string>"
prefs telas '<string name="prefs">{&quot;unidade&quot;:&quot;kwh&quot;,&quot;tarifa&quot;:0.95}</string>'
adb shell "chown -R $U:$U /data/data/$P/shared_prefs; restorecon -R /data/data/$P/shared_prefs"
adb shell am start -W -n $A; sleep 6
adb shell input keyevent KEYCODE_BACK # fecha um possível pedido de permissão, sem sair do app
adb shell am start -n $A; foto 2-diario 5
adb shell input swipe 540 1700 540 500 300; foto 3-diario-rolado
adb shell am start -n $A --es recarga r4; foto 4-recarga-da-notificacao 4
adb shell input text "3850"; foto 5-teclado
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 1
toque 540 2230; foto 6-consumo
toque 900 2230; foto 7-ajustes
adb shell input keyevent KEYCODE_BACK; sleep 1
adb shell cmd uimode night yes; foto 8-escuro 5
echo "--- serviço:"; adb shell dumpsys activity services $P | grep -E "ServiceRecord|isForeground" | head
echo "--- erros:"; adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime: |CONSOLE" | head -40
adb shell pidof $P > /dev/null && echo "app vivo" || echo "APP CAIU"
