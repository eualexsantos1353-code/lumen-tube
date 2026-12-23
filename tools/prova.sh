adb install -g $(ls app/build/outputs/apk/debug/*x86_64*.apk app/build/outputs/apk/debug/*.apk 2>/dev/null | head -1)
adb logcat -c
adb shell am start -n app.lumen.prova.debug/com.github.libretube.prova.ProvaActivity --ez auto true
for i in $(seq 80); do sleep 4; adb logcat -d -s PROVA:I | grep -q "FIM DA PROVA" && break; adb logcat -d | grep -q "FATAL EXCEPTION" && break; done
echo "=====INI"; adb logcat -d -s PROVA:I AndroidRuntime:E; echo "=====FIM"
