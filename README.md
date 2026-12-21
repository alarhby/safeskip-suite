# SafeSkip Suite — مشغل الفيديو الذكي ومحرر التخطي التلقائي (ويب + موبايل نيتف)

منظومة متكاملة من مشروعين منفصلين لتشغيل الفيديو من مصادر متعددة وتخطي المحتوى الحساس والإعلانات تلقائياً عبر ملفات XML قياسية.

## هيكل المشروع

- **`shared/`**:
  - `safeskip-v1.xsd`: مخطط التحقق القياسي لصيغة **SafeSkip XML v1.0**.
  - `sample-skip-profile.xml`: ملف XML جاهز للاختبار يشمل تخطي (`skip`)، تمويه بصري (`blur`)، وكتم صوت (`mute`).
- **`web-app/`** (React + TypeScript + Vite + Express API):
  - مشغل فيديو متعدد المصادر (ملفات محلية، روابط MP4 مباشرة، بث HLS `.m3u8`، YouTube، Vimeo، Google Drive، Dropbox).
  - محرر فترات زمنية احترافي على الشريط الزمني مع اختصارات لوحة المفاتيح (`I`, `O`, `Space`, `←/→`) وتصدير/استيراد XML.
  - مكتبة فيديو مع خادم بث يدعم HTTP Byte-Range (`206 Partial Content`) وتصدير XML عبر API.
- **`mobile-android/`** (Android Native — Kotlin + Jetpack Compose + Media3 ExoPlayer):
  - مشغل فيديو نيتف عالي الأداء يدعم MP4 وHLS وDASH والملفات المحلية (`Storage Access Framework`) ومواقع الاستضافة السحابية.
  - محلل XML نيتف (`SafeSkipXmlParser`) ومحرك تخطي سلس (`SkipEngine`) مع خيار التراجع ("مشاهدة") ومزامنة مباشرة مع مكتبة الويب.

## تشغيل تطبيق الويب وخادم المكتبة

```bash
cd web-app
npm install
# تشغيل خادم مكتبة الفيديو والـ XML (المنفذ 4100)
npm run server
# وفي نافذة أخرى تشغيل واجهة الويب (المنفذ 5173)
npm run dev
```

## تشغيل تطبيق الموبايل (Android Native)

1. افتح المجلد `mobile-android/` في **Android Studio** (Ladybug أو أحدث).
2. تأكد من وجود JDK 17 وAndroid SDK 35.
3. شغّل التطبيق على المحاكي (يتصل افتراضياً بخادم المكتبة على `http://10.0.2.2:4100`) أو على جهاز حقيقي مع تعديل عنوان خادم المكتبة من زر المزامنة في الشريط العلوي.
