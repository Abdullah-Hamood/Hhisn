#!/bin/bash
# اختبار تشغيل «فلتر الحماية» على محاكي: نسمح بالـVPN مسبقًا (appops) ونشغّل نفس مسار الزر، ونتأكد إنه وصل ON.
set -u
APK=$(ls apk/*.apk | head -1)
echo "API: $(adb shell getprop ro.build.version.sdk)"
adb install -r -g "$APK" || { echo "install failed"; exit 1; }
adb shell appops set om.hisn ACTIVATE_VPN allow
adb logcat -c
adb shell am start -W -n om.hisn/.MainActivity --ez hisn_test_start true
ok=0
for i in $(seq 1 90); do
  T=$(adb logcat -d -s HisnTrace:I)
  if echo "$T" | grep -q 'HisnTrace: ON'; then ok=1; break; fi
  if echo "$T" | grep -q 'ERROR'; then break; fi
  sleep 2
done
echo "===== HisnTrace ====="
adb logcat -d -s HisnTrace:I | tail -40
echo "===== errors ====="
adb logcat -d AndroidRuntime:E Hisn:V ActivityManager:W '*:S' | tail -60
echo "===== vpn ====="
adb shell dumpsys connectivity | grep -i -m5 'VPN' || true
if [ $ok = 1 ]; then echo "SMOKE OK"; else echo "SMOKE FAILED"; exit 1; fi
