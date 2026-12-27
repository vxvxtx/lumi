#!/bin/bash
set -u
TOPIC=lumi-emu-$RANDOM
python3 tools/fake_strip.py 8099 1884 $TOPIC > /tmp/strip.log 2>&1 &
sleep 2
APK=$(ls Lumi-*.apk | head -1)
adb shell settings put global hide_error_dialogs 1
sleep 30

# Зміна ключа: оновлення поверх старого підпису має пройти, а повернення на старий ключ ні
T=$(mktemp -d)
keytool -genkeypair -storetype PKCS12 -keystore $T/new.p12 -storepass testtest -alias lumi -keyalg RSA -keysize 4096 -validity 9999 -dname CN=test 2>/dev/null
echo -n testtest > $T/pass; keytool -genkeypair -keystore $T/old.jks -storepass lumi-app -keypass lumi-app -alias lumi -keyalg RSA -validity 9999 -dname CN=old 2>/dev/null
export LUMI_SIGNING=$(tar -c -C $T new.p12 pass old.jks | base64 -w0)
bash tools/sign.sh $APK /tmp/rotated.apk || echo "FAIL підпис новим ключем"
"$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)apksigner" sign --ks $T/old.jks --ks-pass pass:lumi-app --out /tmp/old.apk $APK
APK=/tmp/old.apk
RC=0
adb install $APK | tail -1
adb install -r /tmp/rotated.apk 2>&1 | tail -1 | grep -q Success && echo "OK   новий ключ встановився поверх старого" || { echo "FAIL новий ключ поверх старого"; RC=1; }
adb install -r $APK 2>&1 | grep -q "Success" && { echo "FAIL старий ключ прийнято після заміни"; RC=1; } || echo "OK   старий ключ після заміни відхилено"

python3 tools/device_check.py $TOPIC || RC=1
[ $RC = 0 ] || tail -20 /tmp/strip.log
exit $RC
