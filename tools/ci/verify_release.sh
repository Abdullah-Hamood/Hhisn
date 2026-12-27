#!/bin/bash
# يفحص APK الإصدار قبل النشر. يوقف (exit 1) لو:
#  - الـAPK debuggable
#  - موقّع بشهادة "Android Debug"
#  - بصمة الشهادة (SHA-256) تختلف عن البصمة الثابتة في .github/signing/release-cert-sha256.txt
#  - فيه مكتبات x86 أو x86_64
# الاستخدام: verify_release.sh <apk> [--no-pin]   (--no-pin بس لتجربة البناء بمفتاح مؤقت، مو للنشر)
set -u
APK="$1"; MODE="${2:-}"
BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
fail=0
echo "APK: $APK ($(du -h "$APK" | cut -f1))"

CERTS=$("$BT/apksigner" verify --print-certs "$APK" 2>&1) || { echo "FAIL: التوقيع مو صالح"; echo "$CERTS"; exit 1; }
DN=$(echo "$CERTS" | grep -m1 'certificate DN:' | sed 's/.*certificate DN: //')
SHA=$(echo "$CERTS" | grep -m1 'certificate SHA-256 digest:' | sed 's/.*digest: //' | tr -d ' :' | tr 'a-f' 'A-F')
echo "DN: $DN"
echo "SHA-256: $SHA"
if echo "$DN" | grep -qi 'CN=Android Debug'; then echo "FAIL: موقّع بمفتاح Android Debug"; fail=1; else echo "OK: مو مفتاح Android Debug"; fi

if "$BT/aapt2" dump badging "$APK" 2>/dev/null | grep -q 'application-debuggable'; then echo "FAIL: الـAPK debuggable"; fail=1; else echo "OK: مو debuggable"; fi

LIBS=$(unzip -l "$APK" | grep -o 'lib/[^/]*/' | sort -u | tr '\n' ' ')
echo "ABIs: $LIBS"
if echo "$LIBS" | grep -qE 'lib/x86(_64)?/'; then echo "FAIL: فيه x86/x86_64"; fail=1; else echo "OK: ما فيه x86 ولا x86_64"; fi

if [ "$MODE" != "--no-pin" ]; then
  PIN=$(grep -v '^#' .github/signing/release-cert-sha256.txt | head -1 | tr -d ' :\r' | tr 'a-f' 'A-F')
  if [ "$PIN" = "PENDING" ] || [ -z "$PIN" ]; then echo "FAIL: البصمة الثابتة ما انضافت للحين (.github/signing/release-cert-sha256.txt)"; fail=1
  elif [ "$PIN" != "$SHA" ]; then echo "FAIL: بصمة الشهادة تختلف عن البصمة الثابتة ($PIN)"; fail=1
  else echo "OK: البصمة تطابق البصمة الثابتة"; fi
else
  echo "SKIP: فحص البصمة (تجربة بمفتاح مؤقت)"
fi
[ $fail = 0 ] && echo "VERIFY OK" || echo "VERIFY FAILED"
exit $fail
