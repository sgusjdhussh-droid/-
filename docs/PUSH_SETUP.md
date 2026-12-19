# تفعيل قناة الإشعارات (Push) في وصال

النسخة `v1.122.0` بخلّت التطبيق **ينام** بدل ما يفضل شغّال في الخلفية. التوصيل
بيبقى بالأحداث: لما حد يبعتلك، السيرفر بيقول للتطبيق «فيه حاجة اتغيّرت في
المحادثة دي» والتطبيق بيعمل مزامنة واحدة ويقف.

الجزء الوحيد اللي فاضل هو: **إزاي التطبيق يصحى من جوه لما أندرويد يكون قفل
التطبيق خالص؟** — وده اللي الـ Push بيعمله.

---

## ١) إيه اللي موجود فعلاً من غير أي إعداد

| الحالة | إيه اللي بيحصل |
| --- | --- |
| التطبيق مفتوح | الرسالة بتوصل فورًا (أقل من ثانية) — عن طريق إشارة Realtime. |
| التطبيق في الخلفية بس الـ process لسه شغّال | الرسالة بتوصل فورًا — نفس الإشارة، والتطبيق بيعمل المزامنة ويطلب الإشعار وبينام تاني. |
| أندرويد قفل الـ process (سحبت التطبيق، الذاكرة خلصت، الجهاز اتقفل) | مفيش حاجة بيوصل غير الـ **Push** (لو متفعّل) أو الـ sweep الأخير كل ٣٠ دقيقة. |

يعني من غير Firebase: كل حاجة شغّالة، بس لما أندرويد يقفل التطبيق تمامًا
مش هتوصل إشعارات فورًا.

---

## ٢) إزاي تفعّل الـ Push (Firebase Cloud Messaging)

### الخطوة ١ — مشروع Firebase

1. افتح [console.firebase.google.com](https://console.firebase.google.com) واعمل
   مشروع جديد (أو استخدم مشروع موجود).
2. من **Project settings → General → Your apps → Add app → Android**:
   - اكتب اسم الحزمة: `com.wesal.chat`
   - سجّل الـ SHA-1 بتاع مفتاح التوقيع (من `APK_SIGNER_SHA256.txt` في صفحة الإصدار
     ومن `keytool -list -v -keystore wesal-release.jks`).
   - نزّل ملف **`google-services.json`**.

### الخطوة ٢ — حط الملف جوه التطبيق

انسخ الملف Named ده:

```
android/app/src/main/assets/google-services.json
```

> التطبيق بيقرا الملف ده **وقت التشغيل** ويبني إعدادات Firebase بنفسه — من غير
> أي إضافة للبناء (من غير Google Gradle plugin)، فمفيش حاجة تتفلتر.

### الخطوة ٣ — فعّل Cloud Messaging

من **Project settings → Cloud Messaging → Enable Cloud Messaging** (الخطوة
التانية في إضافة التطبيق).

### الخطوة ٤ — حط مفتاح الخدمة (Service Account) في السيرفر

السيرفر هو اللي بيبعت الـ Push، وهو محتاج مفتاح خدمة Firebase:

1. من [console.firebase.google.com](https://console.firebase.google.com) →
   **Project settings → Service accounts → Generate new private key**.
2. نزّل الملف (JSON) — **وإلا تنسخه لحد تاني**، هو بيفتح باب الإرسال باسمك.
3. حطه في جدول الإعدادات في Supabase:

```sql
insert into public.wesal_push_settings (name, value)
values ('service_account', '<محتوى ملف الـ JSON>')
on conflict (name) do update set value = excluded.value, updated_at = now();
```

4. جرّب:

```bash
curl -X POST "https://rwxfdtlsllzdgxrujcsb.supabase.co/functions/v1/wesal-push" \
  -H "Content-Type: application/json" \
  -H "x-wesal-push-key: <القيمة منwesal_push_settings WHERE name='push_key'>" \
  -d '{"room":"<room hash من 64 حرف hex>","message_id":1,"sender":"and_..."}'
```

لو الرد `{"ok":true,"pushed":1,"dropped":0}` فالقناة شغّالة. لو الرد
`"reason":"no_credentials"` فمفتاح الخدمة لسه متظبّط.

### الخطوة ٥ — جرّب من الموبايل

1. ثبّت نسخة فيها `google-services.json` (الملف جوه `assets/`).
2. سجّل رقمك، وشوف في إعدادات السيرفر:

```sql
select device_id, account_id, left(fcm_token, 24) || '…' from public.wesal_push_devices;
```

3. ابعت رسالة من جهاز تاني — المفروض الإشعار يوصل وهو جوا التطبيق مقفول.

---

## ٣) إزاي بيشتغل من جوه (الأمان)

- **الـ Push مالوش أي محتوى.** بينبعت فيه رقم الغرفة بس — مفيش نص، ومفيش مفتاح.
  الرسالة نفسها بتيجي من المسار المشفّر المعتاد (`wesal_sync`)، فقناة الإشعارات
  **مش تقدر تقرا أي محادثة**.
- **الـ token مش بيخرج من الجهاز:** ١٢٨ بت عشوائية، متسجّلة على السيرفر بس، ومفيش
  أي طريقة تانية تعرفه.
- **تسجيل الـ token لازم يثبت إنك صاحب الحساب.** الـ RPC
  (`wesal_register_push_token`) بيطلب **سرّ الحساب** (`auth_token_hash`) مع كل
  تسجيل — والسرّ ده موجود على جهازك بس. يعني معرفة رقم الحساب (والرقم ده
  بيتبعت لطرف المحادثة!) **مش كفاية** لتسجيل توكن على حساب حد تاني. نفس
  الكلام على **إشارة الاستقبال** (`wesal_set_account_signal`).
- **لكل جهاز توكنه:** `wesal_push_devices` و`wesal_account_signals` صفوف —
  واحد لكل جهاز. لو سجّلت من موبايل تاني، **الموبايل الأول ما بيتفطّرش**، لأن
  صفوفه اتفضلت زي ما هي. ولو الحساب اتاخد من جهاز تاني (استرجاع بالرقم
  السري)، السرّ بيتغيّر والصفوف القديمة بتتقفل أوتوماتيك.
- **كلمة السر مشتركة بين السيرفر والـ function:** الـ edge function (`wesal-push`)
  بترفض أي طلب مش جاي بالـ header الصح، والـ key موجود في
  `wesal_push_settings` (مش في الكود).
- **أي توكن يبطل** (مسح التطبيق أو تغيير الموبايل) بيتشال أوتوماتيك من
  `wesal_push_devices` أول ما السيرفر يرفضه.

---

## ٤) إزاي أرجّع الـ sweep التلقائي؟

لو Firebase مش مفعّل، التطبيق بيعمل مسح أخير **كل ٣٠ دقيقة** بس. ده يكفي
fallback، بس مش بديل عن الـ Push. أول ما الـ Push يشتغل، الـ sweep بيختفي
أوتوماتيك (`PushManager.isAvailable` بيخلي `WesalApp` يلغي الـ work كله).
