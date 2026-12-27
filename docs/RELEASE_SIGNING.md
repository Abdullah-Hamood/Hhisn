# توقيع إصدارات حِصن (مرة وحدة بس)

حِصن ينبني في جت هب ويتوقّع بمفتاح ثابت محفوظ في **GitHub Secrets**. المفتاح نفسه **ما ينحفظ في المستودع أبد**.
لو ضاع المفتاح، ما تقدر تنزّل تحديث يتثبت فوق النسخة القديمة، والكل لازم يحذف ويثبّت من جديد. فاحفظه زين.

## 1) تولّد المفتاح على ويندوز (PowerShell)

`keytool` يجي مع Android Studio:

```powershell
cd $HOME\Documents
& "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -genkeypair -v -keystore hisn-release.jks -storetype PKCS12 -alias hisn -keyalg RSA -keysize 4096 -validity 10000
```

- يسألك كلمة مرور: اختر وحدة قوية واكتبها مرتين. نفس الكلمة تُستخدم للمفتاح بعد (PKCS12).
- يسألك اسمك والمنظمة والمدينة والدولة: اكتب اللي تبغاه (مثل: Hisn / Saham / OM). هذي تظهر في الشهادة.

## 2) تاخذ البصمة (SHA-256)

```powershell
& "C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe" -list -v -keystore hisn-release.jks -alias hisn
```

انسخ السطر اللي يبدأ بـ `SHA256:`. البصمة **مو سرية**، وتنحط في الملف `.github/signing/release-cert-sha256.txt` عشان جت هب يتأكد إن كل إصدار موقّع بنفس المفتاح.

## 3) تحوّل المفتاح لنص base64

```powershell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\Documents\hisn-release.jks")) | Set-Content -NoNewline "$HOME\Documents\hisn-release.b64"
```

## 4) تضيف 4 أسرار في جت هب

المستودع ← Settings ← Secrets and variables ← Actions ← **New repository secret**:

| الاسم | القيمة |
|---|---|
| `HISN_KEYSTORE_BASE64` | محتوى الملف `hisn-release.b64` كامل |
| `HISN_KEYSTORE_PASSWORD` | كلمة المرور |
| `HISN_KEY_ALIAS` | `hisn` |
| `HISN_KEY_PASSWORD` | نفس كلمة المرور |

بعدها احذف `hisn-release.b64` من جهازك.

## 5) نسخة احتياطية

- انسخ `hisn-release.jks` في مكانين على الأقل: فلاش USB، وملف مضغوط بكلمة مرور في جوجل درايف (أو أي تخزين).
- احفظ كلمة المرور في مدير كلمات مرور، أو اكتبها على ورق في مكان آمن.
- لا ترسل المفتاح ولا كلمة المرور لأي أحد، ولا تحطها في المستودع.

## 6) الإصدار

لما تنشر إصدار (Release) جديد، جت هب يبني نسخة release، ويوقّعها بالمفتاح، ويفحص قبل ما يرفقها:
مو debuggable، مو موقّعة بـ Android Debug، البصمة نفس البصمة الثابتة، وما فيها x86. لو أي شي غلط، النشر يوقف.
