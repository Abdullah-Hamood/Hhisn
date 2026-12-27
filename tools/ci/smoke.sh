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
# بعض نسخ أندرويد (15+) ما تقبل السماح المسبق بـ appops، فنضغط «موافق» في نافذة طلب الـVPN بنفسنا
tap_ok() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || return 1
  XML=$(adb shell cat /sdcard/ui.xml)
  # نافذة «التطبيق لا يستجيب» من المحاكي نفسه: نضغط «انتظار» أول
  PAT='text="(OK|Ok|موافق)"|resource-id="android:id/button1"'
  echo "$XML" | grep -q "isn't responding" && PAT='text="Wait"'
  B=$(echo "$XML" | tr '>' '\n' | grep -i -E "$PAT" | head -1 | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | grep -o '[0-9]*' | tr '\n' ' ')
  [ -z "$B" ] && return 1
  set -- $B
  adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))
  # «انتظار» ما تنحسب من محاولات الموافقة
  if [ "$PAT" = 'text="Wait"' ]; then echo "tapped ANR Wait"; return 2; fi
  echo "tapped VPN consent OK"
}
tapped=0
for i in $(seq 1 90); do
  T=$(adb logcat -d -s HisnTrace:I)
  if [ $tapped -lt 15 ] && echo "$T" | grep -q 'prepare -> asking' && [ $((i % 2)) = 0 ]; then
    sleep 1; tap_ok; [ $? = 0 ] && tapped=$((tapped + 1))
  fi
  if echo "$T" | grep -q 'HisnTrace: ON'; then ok=1; break; fi
  if echo "$T" | grep -q 'ERROR'; then break; fi
  sleep 2
done
echo "===== HisnTrace ====="
adb logcat -d -s HisnTrace:I | tail -40
echo "===== errors ====="
adb logcat -d AndroidRuntime:E Hisn:V ActivityManager:W '*:S' | tail -60
echo "===== screen ====="
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml | tr '>' '\n' | grep -o 'text="[^"]*"' | grep -v 'text=""' | head -20
echo "===== vpn ====="
adb shell dumpsys connectivity | grep -i -m5 'VPN' || true
if [ $ok = 1 ]; then echo "SMOKE OK"; else echo "SMOKE FAILED"; exit 1; fi
