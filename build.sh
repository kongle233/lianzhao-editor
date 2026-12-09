#!/bin/bash
set -e
cd /opt/lzapk
AJ=$(ls /usr/lib/android-sdk/platforms/*/android.jar | head -1)
rm -rf gen obj dex out stubobj
mkdir -p gen obj dex out stubobj

echo "== Xposed 桩（仅编译用）"
javac -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath "$AJ" -d stubobj $(find stub -name '*.java')
( cd stubobj && jar cf ../xposed-stub.jar . )

echo "== R.java"
aapt package -f -m -J gen -M AndroidManifest.xml -S res -I "$AJ"

echo "== javac"
javac -nowarn -encoding UTF-8 -source 8 -target 8 -bootclasspath "$AJ" \
  -classpath "$AJ:xposed-stub.jar" -d obj $(find src gen -name '*.java')

echo "== dex（只含应用类，不含桩）"
( cd obj && dalvik-exchange --dex --min-sdk-version=24 --output=../dex/classes.dex $(find com -name '*.class') )
ls -l dex/classes.dex

echo "== package"
aapt package -f -M AndroidManifest.xml -S res -A assets -I "$AJ" -F out/unsigned.apk
cp dex/classes.dex out/classes.dex
( cd out && aapt add unsigned.apk classes.dex >/dev/null )
zipalign -f 4 out/unsigned.apk out/aligned.apk

if [ ! -f debug.keystore ]; then
  keytool -genkeypair -keystore debug.keystore -storepass android -keypass android \
    -alias androiddebugkey -dname "CN=Android Debug,O=Android,C=US" \
    -keyalg RSA -keysize 2048 -validity 10000 >/dev/null 2>&1
fi
apksigner sign --ks debug.keystore --ks-pass pass:android --key-pass pass:android \
  --out out/lianzhao.apk out/aligned.apk
apksigner verify out/lianzhao.apk >/dev/null && echo "签名 OK"
cp out/lianzhao.apk /opt/lzapk/lianzhao.apk
ls -l /opt/lzapk/lianzhao.apk
echo "BUILD OK"
