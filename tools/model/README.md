# تحويل نموذج كشف الصور لـ TFLite

النموذج المضمّن: `app/src/main/assets/models/nsfw_mobilenet_v2_mid.tflite` (4.7 ميجا).
الأصل: **NSFWJS — MobileNetV2 Mid** من حزمة npm `nsfwjs@4.4.0` (Infinite Red)، رخصة **MIT** (`LICENSE-nsfwjs.txt`).
SHA-256: `713e42259d5fc0c72ff37f7fb9593e6bb708b0f63f82b40eccb67030e41e4c7f`

المدخل: صورة 224×224 RGB بقيم 0..1. المخرج 5 احتمالات بهالترتيب: رسم، هنتاي، عادي، إباحي، مثير.

## إعادة التحويل (اختياري)

```
python3 -m venv venv && venv/bin/pip install tensorflow json5
mkdir dl && cd dl && curl -O https://registry.npmjs.org/nsfwjs/-/nsfwjs-4.4.0.tgz && tar xzf nsfwjs-4.4.0.tgz && cd ..
venv/bin/python -I extract.py dl/package/dist/models/mobilenet_v2_mid work/mid      # يطلع model.json والأوزان من ملفات JS
venv/bin/python -I graph2tflite.py work/mid nsfw_mobilenet_v2_mid.tflite            # يبني الرسم بـ TensorFlow ويحوّله
venv/bin/python -I cmp.py nsfw_mobilenet_v2_mid.tflite <مجلد فيه صور .npy 224×224>  # يطبع الاحتمالات والسرعة
```

## التحقق اللي سويته (26 ديسمبر 2026)

- شغّلت النموذج الأصلي بـ TensorFlow.js وملف TFLite على نفس 7 صور عادية (رائد فضاء، قطة، قهوة، صاروخ، نص، رمادي، تشويش): الفرق بين الاثنين أقل من 0.06 في كل الاحتمالات (بسبب الضغط)، وكلها طلعت «عادي» أو «رسم» (أعلى درجة إباحي: 0.003).
- السرعة على كمبيوتر (4 أنوية): حوالي 12 مث للصورة. على الهاتف: **غير مؤكد** (تقديري 30-80 مث حسب الجهاز).
- **ما جرّبته على صور إباحية**. دقة النموذج حسب صفحة NSFWJS حوالي 93%، وهذا رقمهم مو قياسي.
