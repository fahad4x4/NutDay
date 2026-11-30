# تقرير مراجعة تطبيق NutDay

**التاريخ:** 16 نوفمبر 2026
**النطاق:** مراجعة ثابتة (Static Analysis) لكامل الكود المصدري (~9,500 سطر Kotlin)
**المنهجية:** منهجية مهارة `android-logcat-root-cause` — التركيز على الأسباب الجذرية للأعطال (Crash) والتجمّد (ANR) والاستثناءات وقت التشغيل، مع إصلاح Kotlin أدنى وآلية تحقق.
**ملاحظة:** لا يوجد ملف logcat أو crash trace في المشروع، لذا هذه مراجعة استباقية وليست تحليلًا لسجل عطل فعلي.

---

## 1. الملخص التنفيذي

التطبيق **سليم البناء** ويمرّ من كل الفحوصات الآلية التي عرّفها بنفسه:

| الفحص | النتيجة |
|---|---|
| `assembleDebug` / `assembleRelease` | ✅ ناجح |
| `testDebugUnitTest` (21 اختبارًا) | ✅ 21/21 ناجح |
| `lintDebug` مع `warningsAsErrors = true` | ✅ نظيف («No issues found») |

الجودة العامة **عالية**: الكود دفاعي بوضوح (فحوصات `null`، `coerceIn`، `getOrNull`، حماية Zip-Slip وXXE، إدارة صحيحة لموارد MediaMetadataRetriever/Extractor داخل `try/finally`).

**الخلاصة:** لا توجد أي عيوب «Critical» (انهيار حتمي في المسار الطبيعي). أبرز المخاطر الحقيقية هي **مخاطر ANR** ناتجة عن عمليات إدخال/إخراج حاجبة (blocking I/O) تُنفَّذ على الخيط الرئيسي في مسارَي فتح المحرر والتصدير، يليها عدد من نقاط «الانهيار عند الحالة الشاذة» (الوسائط المفقودة، فشل بدء الكاميرا) التي يجب تحصينها.

---

## 2. النتائج مرتبة حسب الخطورة

### 🔴 HIGH — مخاطر ANR (تجمّد الواجهة)

#### H-1: تحليل SVG وقراءة/كتابة الكاش على الخيط الرئيسي
- **الموقع:** `stickers/ImportedStickerRepository.kt` — `ensureArtwork()` (سطر 88) و`preload()` (سطر 112).
- **السبب الجذري:** `ensureArtwork()` تنفّذ عملًا حاجبًا على خيط المستدعي مباشرةً: `readDiskCache()` و`loader.load()` (قراءة ملف SVG + تحليل XML عبر `DocumentBuilderFactory` + أخذ عيّنات `PathMeasure`) و`writeDiskCache()` — **بدون** `withContext(Dispatchers.IO)`. بقية دوال المستودع (`load`, `importZip`, `importFolder`, `importFromInbox`) تغلّف عملها بـ `Dispatchers.IO`، لكن هاتين الدالتين لا تفعلان ذلك. المستدعون مؤكَّدون على الخيط الرئيسي:
  - `EditorViewModel` (عبر `viewModelScope`) عند فتح المحرر أو إضافة/معاينة ملصق مستورد.
  - `VideoExporter.export()` (انظر H-2) عند التصدير.
- **الأثر:** تجمّد واجهة / ANR عند أول استخدام لملصق مستورد (كاش بارد) أو عند تصدير قصة تحتوي ملصقات مستوردة، خصوصًا على الأجهزة المتوسطة.
- **الإصلاح الأدنى:**
  ```kotlin
  suspend fun ensureArtwork(id: String): SvgArtwork? = withContext(Dispatchers.IO) {
      // جسم الدالة الحالي كما هو
  }
  suspend fun preload(ids: Collection<String>) = withContext(Dispatchers.IO) {
      // جسم الدالة الحالي كما هو
  }
  ```
- **التحقق:** فعّل StrictMode لعمليات القرص، ثم افتح المحرر بقصة فيها عدة ملصقات مستوردة وراقب غياب انتهاكات `DiskRead`/`DiskWrite` على الخيط الرئيسي.

#### H-2: كامل مسار التصدير يعمل على الخيط الرئيسي
- **الموقع:** `media/VideoExporter.kt` — الدالة `export()` ملفوفة بالكامل بـ `withContext(Dispatchers.Main.immediate)`، وتتضمن مكالمات حاجبة: `hasAudioTrack()` (سطر 94 — يفتح `MediaExtractor` على ملف الفيديو)، و`importedStickers?.preload(...)` (سطر 95)، و`readMetadata()` (سطر 160 — يفتح `MediaMetadataRetriever` على الملف المُنتج).
- **السبب الجذري:** بالرغم من أن التصدير يعمل داخل `CoroutineWorker` (خيط خلفي)، فإنّ `export()` تقفز صراحةً إلى الخيط الرئيسي (`Main.immediate`) وتنفّذ عليه كل الأعمال المتزامنة قبل أن يبدأ `Transformer` العمل غير المتزامن. فتح/تحليل ملف فيديو بعشرات الميغابايت + تحميل أعمال SVG على الخيط الرئيسي = ANR.
- **الإصلاح الأدنى:** أبقِ العمل الحاجب على `Dispatchers.IO`، ولا تستخدم الخيط الرئيسي إلا حيث يلزم:
  ```kotlin
  // بدل تنفيذ كل شيء داخل Main.immediate:
  val sourceHasAudio = withContext(Dispatchers.IO) { hasAudioTrack(source) }
  withContext(Dispatchers.IO) {
      importedStickers?.preload(request.project.overlays.mapNotNull { it.stickerId })
  }
  // وداخل onCompleted:
  val metadata = withContext(Dispatchers.IO) { readMetadata(output) }
  ```
  (بديل أبسط: غيّر `Dispatchers.Main.immediate` إلى `Dispatchers.Default`؛ فـ`CompletableDeferred.await()` قابل للتعليق من أي خيط ولا يتطلب Looper رئيسيًا.)
- **التحقق:** صدّر مقطع 20 ثانية بدقة 1080p وشغّل `adb shell dumpsys gfxinfo` أو StrictMode؛ يجب ألا يظهر أي `DiskReadViolation` ولا ANR.

---

### 🟠 MEDIUM — انهيار عند الحالات الشاذة / فقدان بيانات

#### M-1: `checkNotNull` على وسيطة التنقّل قد يُسقط التطبيق
- **الموقع:** `EditorViewModel.kt:81`، `ExportViewModel.kt:48`، `ResultViewModel.kt:25` — كلها `checkNotNull(savedStateHandle["projectId"])`.
- **السبب الجذري:** إذا فُتحت هذه الشاشات بدون وسيطة `projectId` (تنقّل خاطئ، أو حالة استعادة غير متوقعة)، يرمي `checkNotNull` استثناء `IllegalStateException` أثناء إنشاء الـ ViewModel فينهار التطبيق دون أي رسالة استرداد.
- **الإصلاح الأدنى:** فشل ناعم بدل الانهيار:
  ```kotlin
  private val projectId: Long? = savedStateHandle["projectId"]
  // في load(): val id = projectId ?: run { setErrorState(); return@launch }
  ```
- **التحقق:** افتح الشاشة عبر تنقّل بدون الوسيطة وتأكد ظهور حالة خطأ لا انهيار.

#### M-2: حلقة الحفظ التلقائي تموت عند أول استثناء (فقدان بيانات صامت)
- **الموقع:** `data/project/ProjectAutoSaver.kt:26-29`.
- **السبب الجذري:** المستهلك `scope.launch { for (save in channel) repository.saveOverlays(...) }` لا يلفّ الاستدعاء بـ `try/catch`. `SupervisorJob` يحمي الأشقاء فقط وليس هذا الـ coroutine نفسه. لو رمى `saveOverlays` (مثل `SQLiteFullException` أو قاعدة بيانات مغلقة)، ينتهي الـ coroutine بالكامل وتتوقف الكتابة التلقائية بصمت لبقية عمر العملية، فتُفقد كل تعديلات التراكبات اللاحقة دون أن يعلم المستخدم.
- **الإصلاح الأدنى:**
  ```kotlin
  scope.launch {
      for (save in channel) {
          runCatching { repository.saveOverlays(save.projectId, save.overlays) }
      }
  }
  ```
- **التحقق:** استخدم mock لـ `saveOverlays` يرمي استثناءً، ثم `enqueue` مرة أخرى وتأكد معالجة الحفظ التالي.

#### M-3: تهيئة مزود الكاميرا خارج نطاق معالجة الأخطاء
- **الموقع:** `ui/capture/CameraController.kt` — داخل `bind()`، السطر `ProcessCameraProvider.getInstance(context).await()` يقع **قبل** كتلة `try/catch`.
- **السبب الجذري:** إذا فشل تهيئة مزود الكاميرا (جهاز/محاكي بلا كاميرا، أو حجز الكاميرا)، ينتشر الاستثناء عبر `viewModelScope.launch { cameraController.bind(...) }` في `CaptureViewModel.bindCamera()` التي لا تحتوي `try/catch`، فينهار التطبيق.
- **الإصلاح الأدنى:**
  ```kotlin
  val cameraProvider = provider ?: runCatching {
      ProcessCameraProvider.getInstance(context).await()
  }.getOrElse { t ->
      _events.tryEmit(CameraEvent.Failure("Camera unavailable", t))
      return
  }.also { provider = it }
  ```
- **التحقق:** افتح شاشة الالتقاط على جهاز بلا كاميرا وتأكد ظهور لوحة الخطأ بدل الانهيار.

#### M-4: بدء التسجيل بدون حماية
- **الموقع:** `ui/capture/CameraController.kt` — داخل `startRecording()`، `recording = pending.start(mainExecutor) { ... }`.
- **السبب الجذري:** `prepareRecording`/`start` قد يرميان استثناءً متزامنًا (مسار إخراج غير قابل للكتابة، حالة غير جاهزة). الاستدعاء ينفَّذ من `onShutter()` على الخيط الرئيسي دون `runCatching`، فينهار التطبيق بدل إصدار حدث `Failure`.
- **الإصلاح الأدنى:**
  ```kotlin
  recording = runCatching {
      pending.start(mainExecutor) { event -> /* ... */ }
  }.getOrElse { t ->
      _events.tryEmit(CameraEvent.Failure("Failed to start recording", t))
      null
  }
  ```
- **التحقق:** جرّب بدء التسجيل بمسار إخراج غير قابل للكتابة وتأكد وصول `Failure` وعدم الانهيار.

#### M-5: محلل مسارات SVG هشّ على المدخلات الناقصة
- **الموقع:** `stickers/PathDataParser.kt` — `nextNumber()` (داخل `SvgPathDataParser.parse`) تقرأ `tokens[index].toFloat()` دون تحقق من الحدود لكل قراءة.
- **السبب الجذري:** أوامر مثل `M 10` (رقم واحد بدل زوج) تجعل القراءة الثانية تقع عند `index == tokens.size` فترمي `IndexOutOfBoundsException`. هذا الاستثناء يُمتصّ لاحقًا في `ensureArtwork` عبر `catch (Throwable)` فلا ينهار التطبيق، لكنه يُفشل تحميل الملصق كاملًا بصمت، ويشير إلى هشاشة المحلل.
- **الإصلاح الأدنى:** اجعل القراءة ترجع `null` عند نهاية القائمة وتوقف الأمر:
  ```kotlin
  fun nextNumberOrNull(): Float? =
      if (index < tokens.size) tokens[index++].toFloat() else null
  // وفي كل أمر: val y = nextNumberOrNull() ?: break
  ```
- **التحقق:** أضف حالات اختبار لسلاسل ناقصة (`"M10"`, `"C 1 2 3"`, `"A 5 5 0 0"`) وتأكد إرجاع قائمة فارغة/جزئية دون رمي.

#### M-6: استيراد المجلدات بدون حد للحجم/العدد
- **الموقع:** `stickers/ImportedStickerRepository.kt` — `copyDocumentTree()` (مسار استيراد مجلد SAF).
- **السبب الجذري:** مسار ZIP له سقف `MAX_IMPORT_BYTES = 200MB` وفحص Zip-Slip، بينما `copyDocumentTree` تنسخ **كل** الملفات عوديًا دون أي سقف للحجم أو العدد، ودون تخطّي الملفات غير ذات الصلة. اختيار مجلد ضخم/عميق يملأ التخزين الداخلي أو يجمّد التطبيق، وعمق الشجرة الكبير قد يسبب `StackOverflowError`.
- **الإصلاح الأدنى:** أضف عدّاد بايتات مطابقًا لمسار ZIP، واقفز عن الملفات غير ذات امتداد `.svg`/`.json`/الصور.
- **التحقق:** حاول استيراد مجلد يحتوي ملفات ضخمة غير ذات صلة وتأكد رفض الاستيراد برسالة خطأ.

---

### 🟡 LOW — تحسينات متانة وأمان

| # | الموقع | الوصف | الإصلاح المقترح |
|---|---|---|---|
| L-1 | `AndroidManifest.xml` — `<receiver ImportStickersReceiver>` | المستقبِل `android:exported="true"` بلا صلاحية، فيمكن لأي تطبيق بثّ `IMPORT_STICKERS` وتشغيل استيراد متكرر (خطر محدود لأن المستقبِل يقرأ صندوق الملفات الخاص بالتطبيق فقط). | اجعله `exported="false"` (سكربت `push_stickers.sh` عبر adb يبقى يعمل لصلاحيات shell). |
| L-2 | `work/ExportWorker.kt:57,130` | `setForeground()` خارج كتلة `try`، ونوع الخدمة `FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING` يُمرَّر فقط على API ≥ 35 (الصلاحية ونوع الخدمة معلنان بالفعل في الـ Manifest). | مرّر النوع أيضًا على API 34، ولفّ `setForeground` بـ `runCatching`. **تحقق على جهاز Android 14.** |
| L-3 | `media/VideoExporter.kt:209,214` | إذا وصل إلغاء بين `onCompleted` و`ensureActive()`، يُحذف ملف اكتمل تصديره للتو ويُبلَّغ عنه كإلغاء. | `if (!completed && output.exists()) output.delete()`. |
| L-4 | `media/VideoExporter.kt` — `CanvasOverlay.configure` | `bitmap.recycle()` على bitmap قد يكون قيد الاستخدام من خط الرندر. (عمليًا المقاس مربّع ثابت فلا يتغير، لكنه نمط غير آمن.) | أنشئ bitmap جديدًا ثم استبدل المرجع دون `recycle` أثناء التصدير. |
| L-5 | `ui/capture/CaptureViewModel.kt` — `stopAndFinalize()` | إذا كان `recording == null` لن يصل حدث `Finalize` أبدًا فتبقى الحالة `FINALIZING` بمؤشر لا نهائي. | أضف مهلة زمنية لتحويلها إلى `ERROR`. |
| L-6 | `ui/capture/CaptureScreen.kt` — `detachPreview()` | يتخطى `release()` أثناء `SAVING/FINALIZING`، فتبقى الكاميرا مربوطة حتى `onCleared`. | حرّر الكاميرا صراحةً عند مغادرة الشاشة بعد اكتمال الحفظ. |
| L-7 | `ui/capture/CaptureScreen.kt` — `permanentlyDenied` | أول رفض يظهر وكأنه «رفض نهائي» لأن `shouldShowRequestPermissionRationale` تعيد `false` قبل أول طلب أيضًا. | تتبّع «هل سبق الطلب» قبل اعتبار الرفض نهائيًا. |
| L-8 | `stickers/SvgStickerLoader.kt:228` — `parseColor` | ترمي `NumberFormatException` على ألوان hex خاطئة ولا تثبّت قنوات `Color.rgb`. | `toIntOrNull(16)` + `coerceIn(0,255)`. |
| L-9 | `ui/about/LicensesScreen.kt:44` | قراءة ملفات التراخيص من الأصول على الخيط الرئيسي أثناء التركيب. | انقلها إلى `Dispatchers.IO` عبر `produceState`. |
| L-10 | `ui/home/HomeViewModel.kt:46` | `deletingId` لا تُصفَّر عند فشل الحذف وغير مستخدمة في الواجهة. | `runCatching` مع إعادة تصفير، أو احذف الحالة الميتة. |

---

### ℹ️ ملاحظات تصميم (ليست أعطالًا)

- **`OverlayRenderer` غير آمن بين الخيوط، لكنه غير مشترك فعليًا.** يوجد مثيلان منفصلان: واحد في `EditorScreen.kt:172` (الخيط الرئيسي) وآخر يُنشأ داخل `VideoExporter.export()` (خيط التصدير). لا مشاركة فعلية عبر الخيوط حاليًا، لكن الأمر يستحق توثيق «لا تشارك المثيل» لأن الفئة تحتفظ بحالة قابلة للتغيير.
- **`EditorScreen` — حلقة استطلاع موضع الفيديو** كل ~33ms باستمرار حتى عند الإيقاف المؤقت: هدر CPU/بطارية (ليست عطلًا). يُفضَّل `Player.Listener` بدل الاستطلاع.
- **`EditorScreen` — `hitTest()`** يستدعي `renderer.setStory(null, ...)` على نفس مثيل المعاينة (يعدّل الحالة المشتركة مؤقتًا). لا عطل، لكنه نمط هشّ.
- **`EditorScreen` — تبويبات اللقطات** تصلّب `repeat(3)`، لكن الوصول للبيانات آمن عبر `getOrNull`.
- **`Navigation/NutDayNavHost.kt:79`** — `val route = backStackEntry.toRoute<ExportRoute>()` كود ميت (لا يُستخدم). يُنصح بتمرير `projectId` صراحةً بدل المفتاح النصي السحري في `ExportViewModel`.

---

## 3. ما هو سليم ويستحق الإشادة

- **Room:** مخطط `1.json` مطابق تمامًا للكيانات (لا تباين أعمدة/أنواع/FK).
- **الأمان في تحليل الملفات:** حماية Zip-Slip صحيحة (`canonicalPath` + رفض `..`)، وحماية XXE ممتازة في `SvgStickerLoader` (`disallow-doctype-decl` + تعطيل الكيانات الخارجية).
- **إدارة الموارد:** `MediaMetadataRetriever`/`MediaExtractor` داخل `try/finally` مع `release()`، والـ bitmaps تُعاد تدويرها بشكل صحيح في `ProjectStorage`.
- **سلامة القوائم:** استخدام `getOrNull`/`firstOrNull`/`removeLastOrNull` في كل مكان بدل الوصول غير الآمن بالمؤشر.
- **معالجة الأخطاء في الطبقات:** `ProjectRepository.toDomain` و`DataStore` محميان بـ `runCatching`/`catch`.
- **الحساب الزمني:** استخدام `SystemClock.elapsedRealtime` متّسق، و`coerceIn` يمنع انحراف الساعة والقسمة على صفر.
- **Media3:** إدارة `DisposableEffect(player).onDispose { release() }` صحيحة، ولا تسريب للمشغّل.

---

## 4. الأولويات المقترحة للتنفيذ

1. **أصلح H-1 وH-2** (نقل I/O إلى `Dispatchers.IO`) — أعلى أثر على تجربة المستخدم.
2. **أصلح M-2** (الحفظ التلقائي) — فقدان بيانات صامت.
3. **أصلح M-1 وM-3 وM-4** (تحصين الانهيارات الشاذة في الكاميرا والتنقّل).
4. **عزّز M-5 وM-6** (صلابة المحلل وحدود الاستيراد).
5. نفّذ بنود LOW حسب الأولوية (أهمها L-1 الأمان وL-2 التوافق مع Android 14).

---

## 5. اختبارات يُنصح بتنفيذها على جهاز حقيقي

لم تُنفَّذ هنا لعدم توفر جهاز/محاكي بمسرّع (حسب README):

- التقاط وتسجيل كامل بثلاث لقطات ثم تصدير، مع مراقبة `adb shell dumpsys media.camera` للتأكد من تحرير الكاميرا.
- تصدير أثناء التنقّل في المحرر (للتأكد من عزل `OverlayRenderer`).
- تصدير على جهاز **Android 14** (API 34) للتحقق من نوع خدمة المقدمة.
- استيراد حزمة ملصقات عبر ZIP ومجلد SAF وعبر `tools/push_stickers.sh`.
- رفض صلاحية الميكروفون ثم تصدير (مسار بلا مسار صوتي).
- تدوير الشاشة/التنقّل أثناء سحب عنصر في المحرر (للتحقق من حالة الإيماءة).
