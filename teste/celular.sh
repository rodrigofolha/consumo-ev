#!/bin/bash
# Abre o app num celular virtual com dados de exemplo e tira fotos das telas principais.
set -u
APK=$1; DADOS=$2; P=br.dev.consumoev; A=$P/.MainActivity
mkdir -p fotos
foto() { sleep "${2:-2}"; adb exec-out screencap -p > "fotos/$1.png"; echo "foto $1"; }
toque() { adb shell input tap "$1" "$2"; }
adb root; sleep 3; adb wait-for-device
adb shell settings put global window_animation_scale 0
adb shell settings put global hide_error_dialogs 1 # o emulador é lento; não deixa a janela de erro dele cobrir o app
adb shell svc wifi disable; adb shell svc data disable # nada pode chegar à Geely nem ao servidor do mapa
sleep 20
adb install -r "$APK"
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb logcat -c
vida() { echo "--- $1: na frente: $(adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity|mResumedActivity' | tr -d '\r')"
  echo "processo: $(adb shell pidof $P | tr -d '\r')"
  adb logcat -d -b events,crash,system,main | grep -E "am_crash|am_anr|am_proc_died|am_kill|FATAL EXCEPTION|AndroidRuntime: |ANR in|wm_finish_activity|Force finishing" | grep -E "$P|AndroidRuntime|nexuslauncher" | tail -15; }
adb shell am start -W -n $A; vida "logo ao abrir"; foto 1-primeira-vez 30; vida "30 s depois"
adb shell am force-stop $P
D=/data/media/0/Android/data/$P/files/trips; adb shell mkdir -p $D; adb push "$DADOS/." $D/
U=$(adb shell stat -c %u /data/data/$P | tr -d '\r'); adb shell "chown -R $U:ext_data_rw $D; chmod -R 770 $D"
# 1) sem conta: mapa com imagens falsas, já no cache
python3 teste/mapa-falso.py /tmp/mapa; adb shell mkdir -p /data/data/$P/cache/mapa; adb push /tmp/mapa/. /data/data/$P/cache/mapa/ | tail -1
adb shell "chown -R $U:$U /data/data/$P/cache/mapa; restorecon -R /data/data/$P/cache"
adb shell am start -W -n $A; foto 1b-sem-conta 15
toque 324 2230; foto 1c-diario 4
toque 600 1030; foto 1d-viagem 8
adb shell input swipe 540 1700 540 900 400; foto 1e-mapa 4
toque 540 1300; foto 1f-mapa-cheio 8
adb shell am force-stop $P
# 2) com conta de mentira: a leitura do carro falha, e o app precisa lidar com isso
prefs() { echo "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map>$2</map>" > /tmp/$1.xml; adb shell mkdir -p /data/data/$P/shared_prefs; adb push /tmp/$1.xml /data/data/$P/shared_prefs/$1.xml; }
prefs geely '<string name="email">teste@exemplo.com</string><string name="token">x</string><string name="userId">1</string><string name="vin">TESTE000000006063</string><string name="series">E22H-G</string><string name="region">NA</string><string name="certPem">x</string><string name="keyPkcs8">eA==</string>'
AGORA=$(($(date +%s)*1000)); VISTO=$((AGORA-720000))
prefs monitor "<boolean name=\"enabled\" value=\"true\" /><string name=\"lastParked\">{&quot;r&quot;:$AGORA,&quot;u&quot;:$VISTO,&quot;s&quot;:63,&quot;k&quot;:241,&quot;o&quot;:14699.9,&quot;la&quot;:-8.0396,&quot;lo&quot;:-34.9205,&quot;e&quot;:0}</string>"
prefs telas '<string name="prefs">{&quot;unidade&quot;:&quot;kwh&quot;,&quot;tarifa&quot;:0.95,&quot;litro&quot;:6.2,&quot;kml&quot;:12,&quot;fatura&quot;:11}</string>'
adb shell "chown -R $U:$U /data/data/$P/shared_prefs; restorecon -R /data/data/$P/shared_prefs"
adb shell am start -W -n $A; sleep 6
adb shell input keyevent KEYCODE_BACK # fecha um possível pedido de permissão, sem sair do app
adb shell am start -n $A; foto 2-carro 12
adb shell input swipe 540 1700 540 700 400; foto 3-carro-rolado 3
adb shell am start -n $A --es recarga r4; foto 4-recarga-da-notificacao 6
toque 540 1560; sleep 3; adb shell input text "38,50"; foto 5-teclado 3
adb shell input keyevent KEYCODE_BACK; sleep 1; adb shell input keyevent KEYCODE_BACK; sleep 1
toque 540 2230; foto 6-consumo 3
toque 756 2230; foto 6b-custos 3
adb shell input swipe 540 1700 540 700 400; foto 6c-custos-rolado 3
toque 972 2230; foto 7-ajustes 3
toque 540 420; foto 7b-conta 3
adb shell input keyevent KEYCODE_BACK; sleep 1; toque 324 2230; sleep 2
adb shell input swipe 540 1900 540 300 300; sleep 1; adb shell input swipe 540 1900 540 700 300; sleep 2; toque 600 1300; foto 7c-viagem 3
adb shell cmd uimode night yes; foto 8-escuro 15
postadas() { adb shell dumpsys notification --noredact | tr -d '\r' | awk -v p="pkg=$P " '/NotificationRecord\(/ {ok = index($0, p) > 0; if (ok) {match($0, /id=[0-9]+/); id = substr($0, RSTART, RLENGTH)}} ok && /mUpdateTimeMs|mCreationTimeMs/ {gsub(/^ +/, ""); print id, $0}' | sort -u | tr '\n' ' '; }
echo "--- notificações antes: $(postadas)"
for i in 1 2 3 4 5; do adb shell am start -n $A > /dev/null; sleep 4; adb shell input keyevent KEYCODE_HOME; sleep 2; done # cada volta ao app pede uma leitura
echo "--- notificações depois de 5 leituras: $(postadas)"
adb shell cmd statusbar expand-notifications; foto 9-notificacoes 4; echo "--- registro bruto:"; adb shell dumpsys notification --noredact | grep -A70 "NotificationRecord(.*pkg=$P" | grep -iE "NotificationRecord|TimeMs|android.text|importance=" | head -20; adb shell cmd statusbar collapse; adb shell am start -n $A > /dev/null; sleep 3
echo "--- próxima leitura:"; adb shell dumpsys alarm | grep -A6 "$P" | grep -E "tag=|when=|origWhen|policyWhen" | head -6
vida "no fim"; echo "--- serviço:"; adb shell dumpsys activity services $P | grep -E "ServiceRecord|isForeground" | head
echo "--- erros:"; adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime: |CONSOLE" | head -40
adb shell pidof $P > /dev/null && echo "app vivo" || echo "APP CAIU"
