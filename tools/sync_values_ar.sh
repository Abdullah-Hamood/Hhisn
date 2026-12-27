#!/bin/sh
# العربية هي الأساس في values/. ننسخها لـ values-ar عشان جوال لغته عربي (وفيه إنجليزي كلغة ثانية) ما يطلع له values-en.
# شغّله بعد أي تعديل على values/strings.xml أو values/bools.xml.
cd "$(dirname "$0")/.." || exit 1
mkdir -p app/src/main/res/values-ar
cp app/src/main/res/values/strings.xml app/src/main/res/values-ar/strings.xml
cp app/src/main/res/values/bools.xml app/src/main/res/values-ar/bools.xml
