# Last One Falls! — Consolidated Project Reports

This is the single consolidated report file for the project. It replaces the individual V7–V9.8 release notes, validation reports, balance specification, performance profile, quality scorecard and Arabic notes that were previously scattered across the project root. Each section records the document it was merged from in an HTML comment.

**Current release:** 9.8.0 · **Engine:** Godot 4.7 · **Package:** `com.lastonefalls.game`

## Contents

1. Quality Scorecard — Evidence, Not Marketing
2. Autonomous Innovations
3. V7 — Photorealistic Maps (Arabic)
4. V7 Weak-Device Performance Profile
5. V8 — Movement and Sky Notes (Arabic)
6. V9 Changes
7. V9.1 Release Notes (Arabic)
8. V9.2 Release Notes (Arabic)
9. V9.2 Validation Summary
10. V9.3 Progression V2 (English)
11. V9.3 Progression V2 (Arabic)
12. V9.4 Balance Specification
13. V9.4 Balance Release Notes (English)
14. V9.4 Balance Release Notes (Arabic)
15. V9.5 Motion, Contact and Android (English)
16. V9.5 Motion, Contact and Android (Arabic)
17. V9.5 Release Validation Report
18. V9.6 Creative Edition
19. V9.6.1 Cleanup Revision
20. V9.7.0 Mobile Flow (English)
21. V9.7.0 Mobile Flow (Arabic)
22. V9.7.0 Validation Report
23. V9.8.0 Gameplay Corrections (English)
24. V9.8.0 Gameplay Corrections (Arabic)
25. V9.8.0 Validation Report

---

## 1. Quality Scorecard — Evidence, Not Marketing

<!-- Merged from QUALITY_SCORECARD.md -->


| Area | Implemented evidence | Executed verification |
|---|---|---|
| Core loop | Offline bots, LAN multiplayer, five direct modes, Classic tournament, race stages and 26 arenas | Full headless smoke flow passed from spawn through results/menu/lobby |
| Match entry | Progression-safe, deterministic Smart Quick Play with experience-aware bots | 100 seeded runtime configurations plus invalid-unlock cases passed |
| Controls | Touch, keyboard and standard gamepad; editable mobile layout | Compact-touch ownership, repositioning and action-queue runtime suite passed |
| Accessibility | Reduced motion/no flashing, high contrast, text team markers, safe areas and large touch targets | Shared gates, persistence, Arabic/RTL UI and focused post-change tests passed |
| Performance | Four presets, weak-device profile, runtime adaptive 3D scaling and caching | Quality/profile runtime scenes and static invariants passed |
| Reliability | Save backup/migration, host validation, malformed-packet clamps and deterministic director seeds | Cross-process persistence, 35 direct scenes and command-rule fixtures passed |
| Networking | Host-authoritative combat, manual IP, discovery and registration resync | Standard IP, discovery, colour, race-respawn and three-process ENet suites passed |
| Localization | English/Arabic key parity, RTL layouts and Arabic input normalization | 475/475 locale-key parity and Arabic UI runtime suite passed |
| Motion | Ground/air dash, swim, grab/carry/throw, ragdoll and recovery states | Rendered Xvfb/OpenGL suite passed all 20 assertions |
| Android release | Godot 4.7, code 14, target SDK 36, ARMv7 + ARM64 | Complete 105-step release export; signature, alignment, ZIP and metadata checks passed |
| Privacy | No private signing material in source or APK | Filename, private-path and secret-value scans passed |
| Documentation | Root README, architecture map, release notes, autonomous report and explicit limitations | Required report sections enforced by Python tests |

### Current automated evidence

- Python: **273 passed**.
- Static checker: **0 errors**, 2 known dynamic-prefix warnings in 94 scripts.
- Direct Godot scenes: **35/35 passing** with isolated user data.
- Autonomous innovation scene: **0 failures** across difficulty, 100 seeds, unlock safety and accessibility persistence.
- APK: package `com.lastonefalls.game`, version `9.6.0` (code 14), target SDK 36, 618 entries, 529 asset entries.

### Known validation boundary

No physical Android device or Play Console was available, so installation, thermal behavior and store review are not claimed. `aapt2 dump badging` reports one non-blocking orphaned themed-icon reference inherited from the official template; the configured launcher icon, package, signature and alignment all validate.

### Reviewer guidance

Run the commands in `README.md`, inspect section 2 of this report, and distinguish source/runtime evidence from tests that require a rendered display, multiple processes or physical hardware.

---

## 2. Autonomous Innovations

<!-- Merged from AUTONOMOUS_INNOVATIONS.md -->


This report separates implemented work from proposals and records only tests that actually ran.

### IMPLEMENTED

#### Smart Quick Play Director

- Added a one-tap match director that selects only unlocked content.
- Enforces mode/map compatibility and canonical map population bands.
- Gives first-time players a readable four-player FFA introduction whenever that unlocked pair exists.
- Adapts bot difficulty conservatively from completed matches, wins, rank and level.
- Stores deterministic seeds so generated matches are reproducible.
- Returns no configuration rather than silently bypassing progression when unlocks contain no valid pair.

#### Accessibility & Comfort Suite

- Added a dedicated English/Arabic Accessibility settings category.
- Added reduced-motion/no-flashing behavior across menu introduction and ambient drift, generic and menu-specific button transitions, camera trauma, dash FOV kick, offline/online hit freeze, HUD GO/announcement motion, final-seconds flashing and rank-up celebration.
- A live reduced-motion toggle cancels active menu intro/ambient tweens and restores a stable static pose.
- Added high-contrast rendering for newly built labels and panels.
- Added optional text team markers to world nameplates and HUD rows so team identity never depends on colour alone.
- Added runtime adaptive performance protection that preserves the saved quality preset.

#### Player-facing polish

- Added evidence-based Personal Match Moments to competitive result screens.
- Added a bilingual root README, architecture map, controls and reproducible validation commands.
- Added Creative Edition release notes and explicit evidence/limitation documentation.
- Synchronized release metadata at version 9.6.0 / Android code 14.

### TECHNICAL IMPROVEMENTS

- Adaptive resolution changes are live-only, bounded, slow and hysteretic; they do not oscillate each frame or overwrite user settings.
- Smart Quick Play is isolated in a pure `RefCounted` director and does not mutate combat, rewards, network authority or unlock data.
- New behavior has Python source invariants and a Godot runtime test across 100 deterministic seeds.
- Godot 4.7 import/parsing, Android API 36 tooling and matching official export templates were validated.
- The final APK was produced by Godot's complete export pipeline, aligned, release-signed through environment-only credentials and independently verified without placing secrets in the project.

### PROBLEMS FOUND AND FIXED

- Accessibility previously depended on separate shake/hit-stop toggles and OS detection; it lacked one complete in-game comfort mode.
- Reduced motion initially left hover/press and HUD emphasis tweens active; those paths are now static, including when the setting changes during the menu intro.
- Team communication used colour/rings without an optional textual marker on every player/HUD row.
- New players had to understand detailed match setup before a full solo game; Smart Quick Play removes that friction without deleting manual setup.
- Runtime quality presets were static; sustained device slowdown had no non-destructive recovery path.
- Result screens reported data accurately but did not turn the player's own round into a memorable positive story.
- A command-rules test retained an intentional hit-freeze from an earlier assertion; the fixture now clears both hit amount and freeze time before locomotion checks.
- Sequential UI tests contaminated one another through shared user data; direct-scene validation now uses isolated `XDG_DATA_HOME` directories.
- Android export was blocked by missing tooling; JDK 17, Android platform/build tools 36.0.0 and matching Godot 4.7 templates were installed for the verified export.

### FILES MODIFIED

- `project.godot`
- `export_presets.cfg`
- `scripts/cartoon_ui.gd`
- `scripts/game_manager.gd`
- `scripts/gameplay_hud.gd`
- `scripts/locale.gd`
- `scripts/main_menu.gd`
- `scripts/mobile_ux.gd`
- `scripts/player_controller.gd`
- `scripts/results_screen.gd`
- `scripts/settings_manager.gd`
- `scripts/settings_menu.gd`
- `scripts/ui_kit.gd`
- `tests/command_rules_test.gd`
- `tests/test_ui_ux_invariants.py`
- `tests/test_v92_controls_audio.py`
- `tests/test_v95_motion_android_invariants.py`
- `tools/ui_capture.gd`

### FILES ADDED

- `scripts/match_director.gd`
- `scripts/match_director.gd.uid`
- `tests/test_v96_autonomous_innovations.py`
- `tests/autonomous_innovations_test.gd`
- `tests/autonomous_innovations_test.gd.uid`
- `tests/autonomous_innovations_test.tscn`
- `README.md`
- `docs/REPORTS.md` (this consolidated report)

### TESTS EXECUTED

- Immutable 9.5 baseline archive: ZIP integrity passed; 713/713 manifest entries matched; baseline Python suite returned `266 passed`.
- Final Python suite: `273 passed`.
- Final static checker: `0 errors, 2 known dynamic-resource-prefix warnings in 94 scripts`.
- Godot 4.7 editor import/script registration: exit 0 with no script parse failure.
- Autonomous innovation runtime: all adaptive difficulty, 100-seed director, progression-safety, persistence and accessibility-gate checks passed with `0 failure(s)`.
- Direct Godot runtime coverage: all 35 directly invokable scenes have passing isolated-user-data evidence; focused post-motion runs for Arabic UI, command rules and full smoke flow also returned `0 failure(s)`.
- Multiprocess networking: standard IP, LAN discovery, colour replication, race respawn and three-process registration passed for every process.
- Cross-process persistence: a fresh process loaded the progression profile written by the prior process.
- Rendered Xvfb/OpenGL animation suite: all 20 spawn, locomotion, planted-foot, carry, throw, ragdoll and recovery assertions passed.
- Android export: Godot completed all 105 export steps; package `com.lastonefalls.game`, version `9.6.0` / code `14`, target SDK 36, ARMv7 + ARM64.
- APK verification: archive integrity, APK signature, 16 KiB page-aware zip alignment, 618 ZIP entries, 529 asset entries and package metadata passed. Private path/value scans found no signing material.

### NOT IMPLEMENTED

- Physical-device Android installation, thermal testing and store-console review could not be executed because no Android device or Play Console access was available.
- The Android resource inspector emits one non-blocking warning for an unused template `themed_icon.xml` reference; the launcher icon resource, signature, alignment and package validation pass.
- Public internet matchmaking/backend authority was not added because it requires external infrastructure, accounts, deployment and a product decision. LAN and offline play remain complete.
- Monetization, advertising and analytics were intentionally not invented; they require explicit privacy/business decisions.
- No subjective “100/100” score is fabricated. Quality claims are tied to reproducible evidence and transparent limitations.

### PROPOSALS — NOT IMPLEMENTED

- Optional dedicated servers with server-authoritative progression.
- Platform achievements and cloud saves after target stores are chosen.
- Additional languages after native-speaker review is available.

---

## 3. V7 — Photorealistic Maps (Arabic)

<!-- Merged from ملاحظات_الإصدار_V7.md -->


### أهم التغييرات

- إعادة تصميم الخرائط الثلاث والعشرين بالكامل بخامات فوتوغرافية واقعية على المجسمات ثلاثية الأبعاد الحقيقية.
- إضافة سبع مجموعات خامات مشتركة ومحسّنة: الخرسانة، الحجر، الخشب، السيراميك، المعدن، المطاط، والقماش.
- كل خامة تستخدم صورة لون وخريطة Normal بدقة 512×512، مع ضغط VRAM وMipmaps وحد أقصى 512 بكسل.
- تحديث الأرضيات والجدران والأثاث والعوائق مع الحفاظ على الأبعاد، التصادمات، الملاحة، الكاميرا، ووضوح اللعب.
- تجديد صور اختيار جميع الخرائط الـ23 لتطابق المظهر الواقعي الجديد.

### الأداء والتوافق

- جميع مستويات الجودة تستخدم نفس المظهر الفوتوغرافي المحسّن؛ لا تعود الأجهزة الضعيفة إلى أرضيات مسطحة الألوان.
- وضع POTATO يخفّض تكلفة العرض فقط عبر دقة العرض الداخلية، الظلال، المؤثرات، والزخارف البعيدة.
- في الاختبار المقارن البرمجي على الخريطة 14، حقق POTATO معدل عرض أعلى بـ2.38 مرة من HIGH، مع تقليل استدعاءات الرسم 60.9% وذاكرة خامات العارض 53.8%.
- لا توجد انعكاسات لحظية مكلفة أو إزاحة هندسية أو مسارات خامات منفصلة للأجهزة القوية.

### السماء والإضاءة

- يبقى الوضع الليلي هو الوضع الافتراضي.
- يبقى خياران فقط للاختيار: النهار الجديد والليل القمري الجديد.
- لا يوجد خيار دورة نهار/ليل تلقائية.
- يحتفظ الليل بالقمر المرئي وبإضاءة أخف انخفاضًا من النهار.

### التحقق

- Godot 4.7: استيراد وتحليل ناجحان دون أخطاء موارد أو سكربتات.
- اختبارات Python: 243 ناجحة.
- الفاحص الساكن: 0 أخطاء.
- اختبارات Godot المباشرة: جميع المشاهد الـ35 ناجحة، بما فيها الشبكة متعددة العمليات، الرسوم المتحركة، POTATO، السقوط، وتغطية الخرائط.
- إنشاء جميع الخرائط من 0 إلى 22 دون أي فشل.
- فحص خامات V7 وقت التشغيل: 9 من 9 ناجحة.

### التشغيل

افتح `project.godot` باستخدام Godot 4.7 Stable. مجلد `.godot` غير موجود داخل الحزمة عمدًا، وسيعيد المحرك إنشاء ملفات الاستيراد المؤقتة عند الفتح الأول.

---

### Last One Falls! — V7 Photorealistic Maps

All 23 maps now use compact shared photographic albedo/normal materials on the existing true 3D geometry. Gameplay dimensions, collisions, navigation, camera behavior, the curated palette split, default moonlit night, and exactly two fixed sky choices are preserved. The project is validated with Godot 4.7 Stable; all 35 Godot regression scenes and all 243 Python tests pass.

---

## 4. V7 Weak-Device Performance Profile

<!-- Merged from V7_PERFORMANCE_PROFILE.md -->


**Date:** 2026-11-18  
**Scene:** Map 14, 3 bots, 1280×720 window, 3 s warm-up + 12 s sample  
**Renderer:** Godot 4.7 Compatibility renderer under Xvfb/Mesa llvmpipe (software rendering)

This is a controlled comparative regression profile, not a prediction of FPS on a specific phone or GPU. The software renderer is intentionally conservative; the relative HIGH/POTATO cost and memory deltas are the useful results.

| Metric | POTATO | HIGH | Result |
|---|---:|---:|---:|
| Internal 3D scale | 0.50 | 1.00 | POTATO renders at half linear resolution |
| Average FPS | 17.87 | 7.50 | 2.38× POTATO throughput |
| Average frame time | 55.96 ms | 133.35 ms | 58.0% lower on POTATO |
| P95 frame time | 75.54 ms | 142.25 ms | 46.9% lower on POTATO |
| 1% low FPS | 11.67 | 6.85 | 1.70× POTATO |
| Average draw calls | 102.1 | 260.7 | 60.9% fewer on POTATO |
| Average rendered objects | 215.6 | 359.7 | 40.1% fewer on POTATO |
| Average primitives | 25618 | 176115 | 85.5% fewer on POTATO |
| Renderer texture memory | 37.4 MiB | 81.0 MiB | 53.8% lower on POTATO |
| Renderer video memory | 45.1 MiB | 89.0 MiB | 49.3% lower on POTATO |
| Peak process RSS | 499.7 MiB | 577.3 MiB | 13.4% lower on POTATO |

### Interpretation

- POTATO preserves the same shared compressed photographic surface library while reducing render scale, optional effects, shadows, distant decor, and geometry detail.
- The profile shows the intended weak-device behavior: 2.38× average rendering throughput, 60.9% fewer draw calls, 53.8% lower renderer texture memory, and 13.4% lower peak process RSS than HIGH in this scene.
- Material-parity tests and runtime captures separately verify that quality tiers do not switch back to flat-color map materials.

Raw logs: `v7_test_logs/profile_potato.log` and `v7_test_logs/profile_high.log` outside the release project. The reproducible in-project harness is `tests/v7_weak_device_profile.tscn`.

---

## 5. V8 — Movement and Sky Notes (Arabic)

<!-- Merged from ملاحظات_V8.md -->


### الحركة (player_controller.gd)
- صعود تلقائي للحواف حتى 0.55م (سلالم، حواف، سجاد) بدون زر قفز.
- قفز تلقائي فوق العوائق حتى 1.4م (كنبة، طاولة، صندوق، سرير) — إعداد "قفز تلقائي" في الإعدادات (يعمل افتراضيًا).
- مساعدة الحافة في الهواء: إذا كانت القدمان أسفل الحافة بأقل من 0.5م تُرفع الشخصية فوقها.
- ثبات أقوى عند النزول (floor_snap 0.3 -> 0.55) وسرعة ثابتة على المنحدرات.
- تحكم أفضل: تسارع 48 / فرملة 54 / تحكم هوائي 0.75 / coyote 0.16 / jump buffer 0.2 / سقوط أسرع 1.25x.
- اصطدام الشخصية 1.6م -> 1.9م ليطابق المجسم (طوله 2.1م). الكاميرا أعلى 10سم.
- لا يعمل أثناء الدوخة أو الدفع القوي، فتبقى الضربات قادرة على إسقاط اللاعبين.

### اللمس (touch_controls.gd)
- عصا حركة عائمة: تظهر تحت إصبعك أينما لمست النصف الأيسر، وتعود لمكانها عند الرفع.

### النهار والليل (sky_dual.gdshader + scenery.gd)
- سماء واحدة إجرائية لكل مستويات الجودة: تدرج لوني، شمس/قمر بهالة، نجوم متلألئة، سحب.
- إضاءة محيطة صحيحة (لون ثابت بدل السماء) وإضاءة أقوى وألوان أوضح (تشبّع 1.12 بدل 0.92).
- الليل أزرق مقمر مقروء، النهار مشرق ودافئ.

### التدريب (tutorial.gd)
- خطوة جديدة 3/6: سلالم (درجات 0.4م) + صندوق لتجربة الصعود. الخطوات أصبحت 6.

### تنبيه
- ملف MANIFEST_SHA256.txt أُعيد توليده. مجلد .godot غير موجود عمدًا.

### إضافات لاحقة
- أنميشن إجرائي: تمدد الجسم أثناء القفز والسقوط، وانضغاط عند الهبوط وبداية القفز (contender_visuals.gd).
- أثاث البيوت أكبر بنسبة 15% ليتناسب مع الشخصية (HOUSE_FURNITURE_SCALE في map_builder.gd) والتصادمات تتبعه.
- صور الخرائط الـ23 أُعيد رسمها كرسومات أسلوبية (سماء، أقراص، بيوت إيزومترية، ترامبولين). ليست لقطات من المحرك.

### الكلاسيك المصنّف + الرانك + الواو (جديد)
- **الواو (WOW):** كل الأوضاع والخرائط القديمة (تحت عنوان "واو" في شاشة اللعب). وضع "حرّة" هو الاسم الجديد للكلاسيك القديم.
- **كلاسيك (بطولة مصنّفة)** زر في أعلى شاشة اللعب، أوفلاين ضد 7 بوتات:
  1. عراك (إسقاطات 60ث): 8 -> 6 (يخرج الأقل نقاطًا).
  2. سباق عوائق (خريطة Race Rush: مطارق دوّارة، مسبح سباحة، منصات قفز، خط نهاية): 6 -> 3. السقوط يرجعك لآخر نقطة حفظ.
  3. نهائي عراك على خريطة صغيرة: الأول بطل.
  - لو خرجت في أي مرحلة تنتهي البطولة ويُحتسب ترتيبك.
- **الرانك:** 8 رتب (برونز، فضة، ذهب، بلاتين، ألماس، كراون، إيس، كونكرر). مكسب من +40 للبطل إلى -16 للأخير. محفوظ في profile.cfg ويظهر في شاشة اللعب والنتائج.
- **السباحة:** منطقة ماء (water_zone.gd): الجذب أخف، زر القفز = اسبح لأعلى، السرعة 72%.
- ملفات جديدة: rank_manager.gd، obstacles/water_zone.gd، assets/maps/map_23.png. افتح المشروع في Godot مرة واحدة ليولّد ملفات الاستيراد.
- غير منفّذ: البطولة أونلاين (تحتاج مزامنة المراحل عبر اللوبي)، ومرحلة سباحة مستقلة.

### تحديث: بطولة من 4 مراحل + سباحة + أرض تختفي + أيقونات رتب
- **المراحل:** 1) الأرض تختفي (8 -> 6)  2) سباق عوائق (6 -> 4)  3) سباق السباحة (4 -> 2)  4) النهائي: الأرض تختفي (2 -> بطل). حُذف العراك من البطولة (ما زال في وضع الواو).
- **خريطة الأرض تختفي (map 24):** شبكة 7x7 بلاطة. المضيف يسقط بلاطات عشوائية كل 2.4ث ثم 0.7ث، وعددها يزيد مع الوقت، إضافة لانهيار البلاطة عند الوقوف عليها. تظهر أيضًا في وضع "حرّة".
- **خريطة السباحة (map 25):** بحيرة كاملة 44x160م بأربعة تيارات (هادئ، جانبي، عكسي، دافع)، مكانس ومصدّات على السطح، جزيرتان كنقاط حفظ، وبوابة نهاية في الماء. السباح يطفو وحده (الماء حتى الصدر)، وزر القفز يرفعه، والحواف تُتسلَّق تلقائيًا حتى 1.3م.
- **أيقونات الرتب:** 8 دروع مرسومة في assets/ranks/ (نقاط الرتبة فوق الدرع). تظهر في شاشة اللعب وفي النتائج.
- **أنميشن الترقية:** عند الصعود لرتبة جديدة: اهتزاز الدرع القديم، وميض أبيض، انفجار شرارات، ظهور الدرع الجديد بقفزة مرنة، ثم "ترقّيت!".
- ملفات صور جديدة تحتاج استيراد من المحرك عند أول فتح: assets/ranks/*.png و assets/maps/map_23..25.png.

### تحديث: ذكاء بوتات "الأرض تختفي"
- البوت يختار أقرب بلاطة سليمة (ليست التي تحت قدميه ولا قرب الحافة)، يركض إليها ويقفز الفجوات. الصعب يعيد التخطيط كل 0.28ث، والسهل كل 0.7ث وبسرعة 75%.
- بطولة الأونلاين ما زالت غير منفّذة.

### تحديث: البطولة أونلاين
- **اللوبي:** زر الوضع يدور: حرّة، فرق، اختباء، إسقاطات، ترامبولين، ثم "كلاسيك — بطولة مصنّفة". عند اختيار الكلاسيك تُقفل الخريطة والبوتات والوقت لأن البطولة تختارها (البوتات تكمل حتى 8 لاعبين، أو عدد اللاعبين لو أكثر).
- **المضيف يدير البطولة:** يحسب من خرج بعد كل مرحلة ويرسل الملخص لكل اللاعبين (`_rpc_classic_info`). المرحلة التالية تبدأ بزر "المرحلة التالية" عند المضيف أو تلقائيًا بعد 12 ثانية.
- **المُقصَون (ومنهم المضيف لو خرج):** يبقون في الغرفة كمتفرجين بكاميرا مدارية بدون شخصية، ويرون النتائج. لا يحتاجون إعادة اتصال.
- **الرانك:** كل لاعب يحصل على نقاطه محليًا مرة واحدة عند خروجه أو نهاية البطولة (حسب ترتيبه من إجمالي اللاعبين)، بدون احتساب كل مرحلة كمباراة منفصلة.
- **عند انتهاء البطولة** المضيف يعيد الجميع للوبي.
- **غير مجرَّب:** لم يُختبر على أجهزة حقيقية. جرّب مع جهازين على الأقل، وخصوصًا خروج المضيف وانقطاع لاعب أثناء مرحلة.

### تحديث: صور جديدة للعوائق والسماء + حمم/مياه/نووي تحت الخرائط
- **مولّد الصور:** `tools/generate_textures.py` (numpy + Pillow). يولّد كل الصور من الصفر ويمكن إعادة تشغيله. الصور إجرائية عالية التفصيل وقابلة للتكرار بدون فواصل، وليست صورًا فوتوغرافية حقيقية (لا يوجد مولّد صور ولا إنترنت في بيئة العمل).
- **خامات الأسطح (ألبيدو + نورمال):** خرسانة بمسام وبقع، حجر مرصوف بفواصل، خشب ألواح بمسامير، سيراميك بفواصل وشروخ، معدن مصقول بخدوش وصدأ، مطاط بنتوءات، قماش منسوج، + جديد: `hazard` (طلاء تحذيري أصفر/أسود على فولاذ متآكل) و`spikes` (فولاذ الأشواك) و`belt` (مطاط السير بنقش شيفرون).
- **ربطها بالعوائق:** ذراع المطرقة والحزام التحذيري = hazard، الأشواك = spikes، السير الناقل = belt، غطاء المصدّات = hazard. باقي البلوكات والأرضيات تستعمل المكتبة القديمة بنفس الأسماء فتحدّثت تلقائيًا.
- **السماء بالصور (assets/sky):** شمس بإكليل وأشعة، قمر بفوهات وبحار قمرية وهالة، خريطة نجوم مع مجرة، سحب نهار وسحب ليل. الشيدر `sky_dual.gdshader` يرسمها، ويرجع للرسم الإجرائي لو ملف ناقص.
- **أرضية الموت تحت كل خريطة:** حمم (متوهجة بشقوق متحركة) أو مياه أو بركة نووية خضراء مشعة، تُختار برقم الخريطة (0 حمم، 1 مياه، 2 نووي). تقع فوق حد السقوط مباشرة فيراها اللاعب وهو يسقط فيها، ويظهر انفجار نار/رذاذ/سحابة سامة عند وصوله. الشيدر: `hazard_surface.gdshader`.
- **ملفات تحتاج استيرادًا:** assets/sky/*.png و assets/textures/realistic/*_emission.png وخامات hazard/spikes/belt/lava/water/toxic.

### تحديث: حمم جارية بفقاعات، موت فوري، أجسام محيطة بصور، سماء أعلى جودة، أزرار متوسطة قابلة للتخصيص
- **توزيع الحمم/المياه/النووي حسب جو الخريطة** (جدول `HAZARD_BY_MAP` في map_builder.gd): حمم للحلبات النارية (سحاب، حلقة، دونات، تويستر، المتحف، الساحة، الحلقة المنقسمة، سباق الاندفاع، الأرض تختفي)، مياه للخرائط الهادئة والجليد والبحيرة، نووي للمصانع والمستودع والنيون والبينبول وطاحونة السير والبلاطات الصغيرة.
- **حركة واضحة:** الصورة تجري بتواء متحرك (تدفّق)، والسطح يموج بأمواج كبيرة، وفقاعات تنتفخ وتنفجر كحلقة متوهجة على السطح، وجسيمات فقاعات تصعد في كل مكان، ونوافير حمم/إشعاع ترمي كتلًا متوهجة للأعلى.
- **موت فوري:** سطح البركة عند ارتفاع الموت تمامًا (FALL_Y + 0.12م) فيموت اللاعب لحظة ملامسته، مع انفجار نار/رذاذ/سحابة سامة.
- **أجسام حول الحلبة بصور:** مدرجات حجرية، جذوع خشب، أوراق شجر (خامة foliage جديدة)، أبراج إشارة (خرسانة/معدن/طلاء تحذيري)، و14 عمود حجري في البركة. المدرجات رُفعت فوق سطح البركة كي تبقى ظاهرة.
- **سماء بجودة أعلى:** شمس 1024 بإكليل وأشعة وحبيبات، قمر 1024 ببحار وفوهات وهالة، نجوم 4096x2048 بمجرة ونجوم ملونة وأشواك حيود، سحب 2048 بتظليل وحواف فضية.
- **الأزرار:** صارت أصغر افتراضيًا (الأفعال 68->54، العصا 100->86). أزرار القوائم ونتائج البطولة بعرض متوسط بدل ملء الشاشة.
- **تخصيص الأزرار (جديد):** الإعدادات > التحكم > "تخصيص الأزرار": اسحب العصا أو القفز أو الضرب أو الإمساك أو الاندفاع لأي مكان، واختر زرًا ثم + أو – (من 0.6x إلى 1.6x). يُحفظ كنسبة من الشاشة. زر "إعادة ضبط" يرجع الكل للوضع الافتراضي.

---

## 6. V9 Changes

<!-- Merged from V9_CHANGES.md -->


- Lava/water/toxic floor: new 1024 px tileable lava textures (crust plates + molten cracks), faster flowing + more
  popping bubbles in the shader, billboard bubble / ember sprites, sparks, glowing basalt rocks and pillars.
- Death: kill plane FALL_Y = -11 and the pool surface sits exactly there (wave crests included). Touching it kills
  instantly, with ember burst + light flash.
- Tiles: falling tiles no longer rotate into their neighbours; ring tiles are all the same size and sized to fit.
- Sky: new high resolution moon (2048, craters + halo), sun, stars with Milky Way, softer clouds.
- Controls: medium buttons (radius 40 base), tighter default layout, editor scale 0.4x-2.0x in 0.05 steps,
  new realistic glossy button / joystick / pause / music images.
- Character: eyes are big white ovals centred on and in front of the model's own eyes (they can never show).
- Regenerate all images: `python3 tools/generate_v9.py` (lava basalt sky ui).

---

## 7. V9.1 Release Notes (Arabic)

<!-- Merged from V9_1_RELEASE_NOTES_AR.md -->


### ملخص التنفيذ

تم فحص مشروع V9 الأصلي بالكامل، ثم إصلاح مشاكل التشغيل والـ respawn وتطوير الجو العام مع الحفاظ على شكل اللعبة، الأداء على الأجهزة الضعيفة، ووضع الليل الافتراضي.

### إصلاحات كانت موجودة أصلًا في V9

- ثلاثة أنواع مختلفة لأرضية الخطر تحت الخرائط: حمم، مياه، ومادة نووية/سامة.
- خامات متحركة للأرضيات الخطرة مع تدفق، موجات، فقاعات إجرائية، جزيئات صاعدة، أعمدة وصخور محيطة.
- ضبط مستوى الموت عند `FALL_Y = -11` ومحاذاة سطح الخطر معه.
- سقوط البلاطات لأسفل دون دوران داخل البلاطات المجاورة، وتوحيد مقاسات بلاطات الحلقات.
- صور محسنة للقمر والشمس والنجوم والسحب.
- تحسين أحجام وترتيب أزرار اللمس ومحرر التحكم.
- تحسين مظهر الشخصية ومنع ظهور عيون النموذج الأصلية خلف العيون الكرتونية.

### الإصلاحات والتحسينات الجديدة في V9.1

#### 1. إصلاح البناء والتوافق مع Godot 4.7

- إصلاح أخطاء استنتاج النوع في `controls_editor.gd` و`touch_controls.gd`.
- إكمال استيراد المشروع واختبار التحليل والتجميع بدون أخطاء GDScript.
- إضافة رقم الإصدار `9.1.0` للمشروع وإعداد تصدير Android.

#### 2. إصلاح Spawn وRespawn

- أصبح Respawn في السباقات والسباحة Host-authoritative بالكامل.
- المضيف يحدد موضع نقطة الحفظ مرة واحدة ويرسله بنفس الإحداثيات لكل الأجهزة عبر RPC موثوق.
- إعادة ضبط حالة الحياة، طلب السقوط القديم، وحالة الإقصاء قبل إعادة اللاعب.
- إضافة حماية قصيرة تمنع تنفيذ تقريري سقوط متكررين أثناء نفس Respawn.
- اختبار مسارات البداية والعودة في الأوضاع العادية، التدريب، Knockout، Trampoline، Race، Swim، وClassic.

#### 3. خريطة Tile Rush

- تم الإبقاء على شبكة البلاط 9×9 كاملة.
- بلاطات Tile Rush أصبحت ثابتة ولا تسقط عند الوقوف عليها.
- تم إيقاف الانهيار المفاجئ لهذه الخريطة فقط، مع بقاء الذراع الدوّارة كعنصر الخطر الأساسي.
- خريطتا Mini Tiles وVanish Floor ما زالتا تحتفظان بميكانيكية البلاطات المتساقطة لأنهما مختلفتان ميكانيكيًا ومقصودتان، وVanish Floor ما زالت مستخدمة في Classic.

#### 4. تدقيق الخرائط المتكررة

- تمت مقارنة الصور المصغرة والبنّاءات والقياسات والعوائق والميكانيكيات لكل الخرائط الـ26.
- لا توجد خريطتان متطابقتان بالكامل؛ لذلك لم تُحذف أي خريطة حتى لا تُحذف خرائط متشابهة في الفكرة فقط.
- خرائط Trampoline المتقاربة تختلف في نصف القطر، قوة القفز، عدد/زوايا المنصات، الألوان ونوع أرضية الخطر.
- Tile Rush وMini Tiles وVanish Floor تختلف في الأبعاد، المركز الثابت، الذراع الدوّارة، وطريقة اختفاء البلاطات.
- تم تجديد الصور المصغرة الفعلية لكل الخرائط الـ26 من هندسة اللعبة الحالية.

#### 5. جو بصري وصوتي جديد

- إضافة تيارات هواء مرئية خفيفة تتحرك ببطء حول الساحات الخارجية.
- إضافة فقاعات/ذرات أو شرر جوي حسب نوع أرضية الخطر.
- إضافة حلقتين صوتيتين جديدتين للرياح والفقاعات بصيغة WAV استيريو 22.05 kHz.
- إضافة Burst بصري عند سقوط اللاعب أو إقصائه.
- ربط المؤثرات بإعداد Effects وبمستوى الجودة دون تغيير شكل الخامات بين الأجهزة.

#### 6. تحسين الأداء للأجهزة الضعيفة

- تعطيل مؤثرات الجو الجديدة بالكامل على Potato وتقليل كثافتها تدريجيًا في Low وMedium.
- تقليل تقسيم شبكة سطح الخطر من 96×96 إلى 32/48/64 حسب مستوى الأداء.
- ضغط خرائط Normal المصدرية مع الحفاظ على دقة 512×512؛ انخفض حجم أزواج الخامات الأساسية السبعة من نحو 5.54 MB إلى 3.15 MB.
- الحفاظ على نفس المظهر الفوتوغرافي المحسن في جميع مستويات الجودة؛ الاختلاف فقط في كثافة التفاصيل والمؤثرات وتكلفة العرض.

#### 7. السماء والليل

- الليل ما زال هو الوضع الافتراضي.
- ما زال هناك خياران فقط للمستخدم: النهار الجديد والليل المقمر.
- لا يوجد خيار دورة تلقائية للنهار والليل.
- الليل مقروء وإضاءته أقل قليلًا فقط من النهار، والقمر ظاهر داخل السماء الليلية.
- بقي التقسيم اليدوي للألوان القديمة والجديدة للخرائط كما هو.

#### 8. تحسينات إضافية

- إضافة أوصاف ناقصة للخرائط 23–25 بالإنجليزية والعربية.
- إكمال المرحلة السادسة في التدريب: دفع البوت إلى منطقة الهدف يعرض رسالة إتمام التدريب.
- إصلاح اختبار الحركة البصري ليعزل الرسوم المتحركة عن اصطدام المطارق، دون تغيير فيزياء اللعب.
- إصلاح أسماء ملفي الملاحظات العربية اللذين كانا يظهران بأسماء مشوهة بعد فك الضغط.

### نتائج التحقق

- `pytest`: **249 passed**.
- اختبار V9.1 داخل Godot: **798 checks passed**.
- إنشاء وفحص جميع الخرائط الـ26: ناجح.
- اختبارات الأوضاع، الجودة، Potato، السماء، اللمس، التدريب، Knockout، Sudden Death والتقدم: ناجحة.
- اختبارات LAN الحقيقية متعددة العمليات، التسجيل، الألوان والمزامنة: ناجحة بدون فشل.
- اختبار الرسوم المتحركة المرئي تحت OpenGL/llvmpipe: ناجح بدون فشل.
- فحص ثابت: **0 errors**؛ التحذيرات المتبقية تخص مسارات صوت/صور يتم تكوينها ديناميكيًا أو لها بديل مولد داخل اللعبة.
- استيراد Godot 4.7 الكامل: ناجح بدون أخطاء Parse أو Compile.

### ملفات التسليم

- `Last_One_Falls_V9_1_Atmosphere_Respawn_Fix.zip` — مشروع Godot V9.1 كامل ونظيف وقابل للفتح والبناء.
- `Last_One_Falls_V9_1_Atmosphere_Respawn_Fix.zip.sha256` — بصمة التحقق SHA-256.

---

## 8. V9.2 Release Notes (Arabic)

<!-- Merged from V9_2_RELEASE_NOTES_AR.md -->


### النتيجة

تم تحديث مشروع Godot إلى الإصدار `9.2.0` مع الحفاظ على إصلاحات V9.1 الخاصة بالخرائط والأجواء وTile Rush وإعادة الظهور الموثوقة.

### أزرار الموبايل

- استُعيدت رسومات الأزرار الكرتونية القديمة الأصلية: عصا الحركة، القفز، اللكمة، الإمساك، الاندفاع، الإيقاف والموسيقى.
- لكل عنصر تحكم موضع وحجم محفوظان بشكل مستقل؛ لا توجد إزاحة جماعية تربط الأزرار ببعضها.
- أثناء اللعب يمكن تثبيت الإصبع على أي عنصر تحكم لمدة 0.55 ثانية ثم سحبه. يتحرك العنصر مع الإصبع وتظهر حلقة تقدّم ثم رفع/هالة متحركة واضحة.
- الإصبع الذي بدأ على زر يظل مملوكاً لهذا الزر حتى رفعه؛ المرور فوق زر مجاور لا يفعّله ولا ينقل ملكية اللمس إليه.
- السحب السريع العادي لا يدخل وضع إعادة التموضع، ولذلك تظل حركة العصا والضغطات والضغط المطوّل العادي تعمل بصورة طبيعية.
- تحفظ المواضع كنِسَب من أبعاد الشاشة، وتُقيّد تلقائياً داخل المنطقة الآمنة القابلة للوصول حول النتوءات والحواف وعند تغيير نسبة أبعاد الهاتف.
- ما زال محرر الأزرار المنفصل يسمح بتحريك كل زر وتغيير حجمه وإعادة ضبط التخطيط.

### الصوت الجديد

- حُذفت ملفات MP3 والتسجيلات الصوتية القديمة ومجلد `assets/audio/voice` بالكامل.
- أضيفت **25** ملفات WAV أصلية جديدة مولدة خصيصاً للمشروع من دون تسجيلات أو حزم عينات أو موسيقى جاهزة:
  - 20 مؤثراً: الواجهة، القفز، الهبوط، الدفع، الضرب، السقوط، تكسّر البلاط، العد التنازلي، البداية، الفوز، الخطوات، الاندفاع الهوائي، إنذار الموت المفاجئ والتقاط القوة.
  - 3 طبقات موسيقية متزامنة: هادئة، توتر، وفوضى/موت مفاجئ.
  - حلقتا أجواء جديدتان للهواء والفقاعات.
- مؤثرات اللعب 44.1 كيلوهرتز أحادية، والموسيقى والأجواء 22.05 كيلوهرتز ستيريو، وكلها PCM‏ 16-bit مناسبة للموبايل.
- يوجد مولّد قابل لإعادة الإنتاج في `tools/generate_original_audio.py` وبيان SHA-256 مستقل في `assets/audio/ORIGINAL_AUDIO_MANIFEST.txt`.
- بقي المولّد الداخلي في الكود كخيار احتياطي فقط إذا تلف أصل صوتي؛ أثناء التشغيل العادي تُحمّل ملفات V9.2 الجديدة.

### ما تم الحفاظ عليه

- جميع الخرائط الـ26 باقية؛ لم تُحذف أي خريطة لأن التدقيق لم يجد نسخاً متطابقة تماماً.
- Tile Rush ما زالت شبكة ثابتة 9×9، بينما تظل Mini Tiles وClassic Vanish Floor بميكانيكياتهما المختلفة.
- بقيت إصلاحات الظهور وإعادة الظهور العادية والتدريب والإقصاء والترامبولين والسباق والسباحة وClassic.
- بقي الوضع الليلي الافتراضي، القمر، وخيارا السماء فقط: النهار الجديد والليل القمري.
- بقيت الخامات الواقعية والأجواء والهواء والفقاعات وتحسينات الأجهزة الضعيفة.

### التحقق

- Pytest: **255 passed**.
- فحص V9 المركّز: **798 checks passed**.
- اختبارات Godot المستقلة: **32/32 passed**، وتشمل اختبار السحب المستقل المتحرك واختبار تحميل بنك الصوت الجديد.
- اختبار إعادة الظهور الشبكي بعمليتين: المضيف والعميل **0 failures**.
- فحص ثابت: **0 errors** (تحذيران معروفان لمسارات ديناميكية للخرائط والرتب).
- استيراد Godot 4.7: ناجح؛ الرسالة الوحيدة الخاصة بالبناء هي غياب Android SDK/build-tools في البيئة.

> لم يتوفر هاتف Android فعلي أو Android SDK في بيئة الاختبار، لذلك التحقق يغطي المشروع ومحاكاة اللمس داخل Godot ولا يدّعي قياس FPS على جهاز فعلي أو إنتاج APK.

---

## 9. V9.2 Validation Summary

<!-- Merged from V9_2_VALIDATION_SUMMARY.md -->


### Release scope

Version `9.2.0` restores the prior cartoon mobile-control art, adds independent in-game hold-and-drag positioning for all five gameplay controls, and completely replaces the shipped audio sources with a new project-original WAV set. V9.1 map, atmosphere, static Tile Rush, authoritative respawn, sky-mode, and weak-device behavior remain intact.

### Controls acceptance checks

| Requirement | Result |
|---|---|
| Old cartoon art restored | PASS — exact SHA-256 checks cover all 10 restored control/HUD PNGs |
| Joystick, Jump, Punch, Grab, Dash independently saved | PASS — separate `ctl_<name>_x/y/s` settings; no group offset |
| Long press then drag while held | PASS — 0.55 s threshold, finger-following saved center |
| Visible movement feedback | PASS — hold-progress ring, lifted scale, pulsing cyan halo, shadow and origin trail; draw frame exercised in Godot |
| Adjacent buttons cannot trigger during drag | PASS — touch ownership never re-hit-tests after touch-down |
| Normal tap/hold and joystick drag preserved | PASS — fast motion cancels reposition candidate; tutorial touch flow passes |
| Different phone shapes | PASS — viewport-fraction persistence plus safe-inset/radius clamping |

### Original audio set

- Old `assets/audio/voice/*.mp3` sources and their import metadata are absent.
- New sources: **25 WAV files**.
  - **20** one-shot gameplay/UI effects at 44.1 kHz, mono, 16-bit PCM.
  - **3** sample-aligned music layers at 22.05 kHz, stereo, 16-bit PCM.
  - **2** ambience loops at 22.05 kHz, stereo, 16-bit PCM.
- Every runtime event, including sudden-death alarm and power-up pickup, resolves to the new WAV bank.
- The audio runtime test confirms imported WAV types, forward looping, all event routes, and both intensity layers.
- `assets/audio/ORIGINAL_AUDIO_MANIFEST.txt` contains source hashes.
- `tools/generate_original_audio.py` deterministically recreates the set from equations and seeded noise, without third-party recordings or samples.

### Automated results

| Suite | Result |
|---|---:|
| Python/pytest | **255 passed** |
| Focused V9 construction/map/atmosphere regression | **798 checks passed** |
| Standalone Godot suite | **32/32 passed** |
| Compact controls + independent drag regression | **0 failures** |
| V9.2 audio import/runtime regression | **0 failures** |
| Two-process authoritative race respawn | **host 0 failures; client 0 failures** |
| Static source check | **0 errors; 2 expected dynamic-path warnings** |
| Godot 4.7 import | **PASS** |

Shutdown-time ObjectDB/resource cleanup diagnostics may appear after successful headless tests; test processes returned exit code 0 and reported zero functional failures.

### Preserved regressions

- 26 distinct maps remain active.
- Tile Rush remains a static 9×9 grid.
- Mini Tiles remains 5×5 and Classic Vanish Floor remains 7×7 with their distinct mechanics.
- Normal, practice, knockout, trampoline, race, swim, and Classic spawn/respawn behavior remains covered.
- Two selectable sky modes remain; night is default and includes the moon.
- Photorealistic map styling and weak-device particle/effect limits remain covered.

### Environment limitation

No Android SDK/export templates or physical Android devices were available. This release is a validated Godot project archive, not an APK; physical-device reach and frame-rate testing remains recommended before store distribution.

---

## 10. V9.3 Progression V2 (English)

<!-- Merged from V9_3_PROGRESSION_RELEASE_NOTES.md -->


### Highlights

Version `9.3.0` adds a backward-compatible progression layer without replacing the existing `ConfigFile` profile system.

- Three rotating daily missions and three rotating weekly missions, with UTC reset countdowns.
- XP, player levels, and claimable rewards through level 25.
- Progressive map and direct-mode unlocks for new profiles.
- Lifetime matches, wins, drops, hider-survival seconds, grabs, and coins earned.
- English and Arabic progression UI in Customization, plus XP and level-up summaries on results.
- Unlock-aware solo and LAN lobby mode/map selectors.

### Save compatibility

- Profiles now carry `profile_version=2`.
- A profile without `profile_version` is treated as v1 and migrated additively.
- No existing persisted key is deleted or renamed.
- Unknown and future keys are retained when the profile is saved.
- Before migration or unreadable-file recovery, the exact old bytes are copied to `user://profile.cfg.bak`.
- Migrated players retain all maps and direct modes that were available before progression locks.
- A fresh profile starts with Free For All and the Cloud, Villa, and Bounce Dome maps.
- Local saves remain intentionally insecure for now. XP and lifetime ranking data are marked for later Nakama/Edgegap mirroring and server authority.

### Match integration

Normal non-practice results update legacy statistics, lifetime statistics, timed missions, coins, and XP in one save. Drops, grabs, and Hide survival time come from the host-authored result snapshot. Classic aggregates authoritative action totals across stages, then records one completed tournament when the player's final placement is known; duplicate summaries cannot pay twice.

### Validation

- Python source suite: **255 passed**.
- Focused V9 construction/map/atmosphere regression: **798 checks passed**.
- Focused Progression V2 runtime scene: **0 failures**, covering v1 migration, raw backup, unknown-key retention, corrupt-file recovery, UTC reset boundaries, XP thresholds, reward idempotency, unlocks, lifetime stats, and Classic exactly-once completion.
- Standalone functional Godot scenes: **34 passed** (33 direct plus the two-process restart persistence scene).
- Multiplayer scenes passed with zero failures: color/profile replication, authoritative race respawn, full LAN match flow, and three-process registration/capacity handling.
- Godot 4.7 editor import/parse: **PASS**.
- Static source check: **0 errors**, with the same two expected dynamic asset-path warnings.

The display-dependent animation screenshot scene is not counted in the headless total because `RenderingServer.frame_post_draw` requires a rendering display. Android SDK/export templates and a physical Android device were unavailable, so this release is a validated Godot project archive rather than an APK; physical-device performance testing remains recommended.

---

## 11. V9.3 Progression V2 (Arabic)

<!-- Merged from V9_3_PROGRESSION_RELEASE_NOTES_AR.md -->


### أهم الإضافات

الإصدار `9.3.0` يضيف نظام تقدم متوافقاً مع ملفات الحفظ القديمة من دون استبدال نظام `ConfigFile` الحالي.

- ثلاث مهمات يومية وثلاث مهمات أسبوعية متجددة مع عدّاد لإعادة الضبط بتوقيت UTC.
- نقاط خبرة ومستويات ومكافآت قابلة للاستلام حتى المستوى 25.
- فتح تدريجي للخرائط وأنماط اللعب المباشرة للحسابات الجديدة.
- إحصاءات دائمة للمباريات والفوز والإسقاط ووقت النجاة كمختبئ والإمساكات والعملات المكتسبة.
- واجهة تقدم كاملة بالإنجليزية والعربية داخل التخصيص، مع عرض الخبرة وارتفاع المستوى في شاشة النتائج.
- قوائم اللعب الفردي ولوبي LAN تعرض الأنماط والخرائط المفتوحة فقط.

### توافق ملفات الحفظ

- أصبح الملف يحمل `profile_version=2`.
- الملف الذي لا يحتوي على `profile_version` يُعامل كملف v1 ويُرحّل بإضافات فقط.
- لا يُحذف أو يُعاد تسمية أي مفتاح محفوظ سابقاً.
- تبقى المفاتيح غير المعروفة والمستقبلية محفوظة عند الكتابة.
- قبل الترحيل أو استعادة ملف غير مقروء، تُنسخ البايتات الأصلية كما هي إلى `user://profile.cfg.bak`.
- اللاعبون الحاليون يحتفظون بكل الخرائط والأنماط المباشرة التي كانت متاحة قبل نظام القفل.
- الحساب الجديد يبدأ بنمط اللعب الحر وخرائط Cloud وVilla وBounce Dome.
- الحفظ المحلي غير آمن عمداً في الوقت الحالي، وتوجد علامات TODO لربط الخبرة والإحصاءات لاحقاً مع Nakama/Edgegap وجعل الخادم مصدر الترتيب الموثوق.

### ربط نهاية المباراة

النتائج العادية خارج التدريب تحدّث الإحصاءات القديمة والدائمة والمهمات والعملات والخبرة في عملية حفظ واحدة. تأتي الإسقاطات والإمساكات ووقت نجاة المختبئ من لقطة النتائج الموثوقة التي ينشئها المضيف. يجمع Classic إحصاءات المراحل، ثم يسجل بطولة واحدة فقط عند معرفة المركز النهائي، ولا يمكن لملخص مكرر صرف المكافأة مرتين.

### التحقق

- اختبارات Python: **255 passed**.
- فحص V9 المركّز: **798 checks passed**.
- اختبار Progression V2 المركّز: **0 failures**، ويغطي ترحيل v1 والنسخة الاحتياطية الخام والحفاظ على المفاتيح والاستعادة وحدود UTC والخبرة والمكافآت ومنع الاستلام المكرر والفتح والإحصاءات وتسجيل Classic مرة واحدة.
- مشاهد Godot الوظيفية المستقلة: **34 ناجحة**.
- اختبارات الشبكة نجحت بدون أخطاء: الألوان والملف الشخصي، إعادة ظهور السباق الموثوقة، مباراة LAN كاملة، واختبار التسجيل والسعة بثلاث عمليات.
- تحليل واستيراد Godot 4.7: ناجح.
- الفحص الثابت: **0 errors** مع تحذيرين معروفين لمسارات أصول ديناميكية.

مشهد لقطات الأنيميشن المعتمد على شاشة عرض غير محسوب ضمن اختبارات headless. لم يتوفر Android SDK أو قوالب التصدير أو هاتف فعلي، لذلك الناتج أرشيف مشروع Godot موثّق وليس APK، ويُنصح باختبار الأداء على أجهزة فعلية قبل النشر.

---

## 12. V9.4 Balance Specification

<!-- Merged from BALANCE_V9_4.md -->


**Balance contract:** `9.4`  
**Target:** approachable party energy with competitive counterplay  
**Primary environments:** solo with bots and LAN are equally supported  
**Authority model:** the host remains the sole authority for combat validation, catches, knockouts, respawns, events, power-ups, results, and team snapshots.

### 1. Design pillars

1. **Readable first.** Global modifiers are short accents, not a permanent ruleset. Long-range attacks and control-removing grabs are bounded.
2. **Skill has answers.** Charged attacks trade speed for reach and force; dash has a clear commitment; grabs allow jump/dash and mash escapes.
3. **Party variance is controlled.** Events and pickups remain fun, but their density scales with population and stops escalating in the final seconds.
4. **Bots play the same game.** Difficulty changes reaction time, perception, accuracy, movement, and decisions—not legal ranges or access to hidden coordinates.
5. **Solo is a real mode.** Normal solo FFA now uses the same elimination, scoring, and progression rules as LAN. Competitive solo always has at least one opponent. Dedicated practice remains separate.
6. **Custom rooms stay flexible.** Map population ranges are recommendations, not hard locks. Match-time controls remain available.

### 2. Core movement and combat

| System | V9.4 value | Intent |
|---|---:|---|
| Run speed | 7.2 m/s | Responsive without invalidating spacing |
| Jump velocity | 9.4 | Keeps existing traversal viable |
| Dash | 16.5 m/s for 0.18 s | Under 3.0 m displacement |
| Dash cooldown | 2.35 s | Strong reposition, not constant immunity |
| Punch range | 1.9–4.45 m | Tap is close; charge controls space |
| Punch force | 7.5–23.0 | Fewer low-interaction one-hit launches |
| Punch lift | 2.2–5.6 | Keeps edge conversions while reducing vertical spikes |
| Punch cooldown | 0.32–0.76 s | Full charge has a real commitment |
| Grab range | 2.35–4.9 m | Slightly longer than punch, no arena-wide hooks |
| Grab cooldown | 0.72–1.02 s | Misses are punishable |
| Charge time | 0.9 s | Full power is telegraphed |
| Host range lenience | 0.42 m | LAN tolerance without excessive reach |
| Grab pull | 13.5 m/s, 1.15 s max | Beats running but ends failed hooks quickly |
| Grab carry | 2.35 s, 72% speed | Time to aim one throw without a long disable |
| Escape | 4 presses in 1.8 s | Responsive counterplay |
| Escape RPC floor | 0.09 s | Rejects macros and duplicate packets |

The host validates state, cooldown, target, enemy relationship, vertical separation, range, submitted attack cone, line of sight, and spawn protection before an attack can affect another player.

### 3. Modes and pacing

| Mode | Default active duration | Key rules |
|---|---:|---|
| Solo/LAN FFA | 90 s | Last contender standing; solo is no longer forced into practice rules |
| Team Brawl | 100 s | Last team standing; timeout uses surviving-team count |
| Hide and Seek | 15 s hide + 180 s seek | Roughly one seeker per four players |
| Knockout | 105 s | Population- and duration-aware mercy target |
| Trampoline Brawl | 105 s | Timed score race; no early target ending |
| Race | 100 s | Checkpoint-authoritative Classic stage |
| Dedicated Practice | 60 s | Respawns and no progression, unchanged as a separate entry |

#### Knockout mercy target

- 2–4 players: base 7
- 5–8 players: base 9
- 9–12 players: base 10
- Rounds of 75 seconds or less: minus 1
- Rounds of 180 seconds or more: plus 2
- Final bound: 5–12

Trampoline Brawl deliberately ignores this target and always runs to time.

#### Hide and Seek roles

`ceil(total players / 4)` seekers, clamped so both roles always exist:

- 2–4 players: 1 seeker
- 5–8 players: 2 seekers
- 9–12 players: 3 seekers

Bots fill the missing role from the host-authored human team snapshot. Rematches still swap team roles.

### 4. Arena Director

Population bands are **2–4**, **5–8**, and **9–12** players.

| Population | Event duration | Early downtime | Late downtime | Max pickups | Pickup spawn window |
|---|---:|---:|---:|---:|---:|
| 2–4 | 6.5 s | 25 s | 20 s | 1 | 12–16 s |
| 5–8 | 7.0 s | 22 s | 17 s | 2 | 9.5–13 s |
| 9–12 | 7.5 s | 19 s | 14 s | 3 | 7.5–11 s |

When one third or fewer contenders remain, arena-event downtime gains four seconds. Power-ups do not newly spawn during the final ten seconds. Tile Tremor affects 2, 3, or 4 eligible tiles by population band.

Sudden Death now starts in the final 20% rather than 25%. It preserves at least 30% of loose floor pieces and scales collapse cadence/count by population.

#### Event modifier strengths

- Speed Surge: 1.15× movement
- Low Gravity: 0.72× gravity and 1.10× jump
- Slippery Floor: 0.55× acceleration and 0.35× deceleration
- Dash Frenzy: 1.45× cooldown recovery

These values keep controls legible and avoid event/power-up stacking from replacing normal combat.

### 5. Power-ups

| Pickup | Duration/effect |
|---|---|
| Speed Star | 6.5 s, 1.20× speed |
| Spring Boots | 7.5 s, 1.28× jump |
| Bubble Shield | 10 s or one absorbed hit |
| Giant Fist | 12 s or next connected punch, 1.65× impulse |
| Magnet | 7 s, 5.5 m rival pull and 6.5 m item attraction |

New items must spawn on reachable floor, at least 2.4 m from living players and 2.5 m from another item. A client pickup packet is only a request: the host verifies ownership, life state, item validity, and distance with a 0.75 m LAN allowance.

### 6. Bot profiles

| Channel | Easy | Medium | Hard |
|---|---:|---:|---:|
| Target scan | 0.65 s | 0.30 s | 0.16 s |
| Visual range | 9 m | 12 m | 15 m |
| Hearing range | 3 m | 4 m | 5 m |
| Attack reaction | 0.78 s | 0.42 s | 0.24 s |
| Attack accuracy | 52% | 76% | 92% |
| Move scale | 68% | 86% | 98% |
| H&S scan | 1.10 s | 0.62 s | 0.32 s |

Attacks are queued and execute only after reaction delay. All profiles use the normal charged attack path, cooldown, range, line-of-sight check, and host validation. Dash decisions are time-based rather than frame-rate-based.

#### Hide and Seek fairness

- Seekers patrol the authored room graph.
- A stationary disguised hider is recognized only at inspection range.
- A moving prop can be recognized farther away when visible, with thresholds based on difficulty.
- Pursuit uses only a perceived location and short memory (0.7/1.3/2.0 seconds).
- Hiders relocate only after perceiving a nearby seeker.
- Hard hiders choose rooms from static map quality and cover geometry, never live seeker coordinates.

### 7. Maps and spawning

Authored map geometry is retained, but start assignment now uses the complete spawn set. Two-player games use opposite authored slots; four-player games use quarter-ring slots; larger games remain evenly distributed. Hide-and-Seek spawn groups are spread independently.

Advisory arena populations:

- Small floating maps: 2–6
- Medium floating maps: 3–9
- Large floating maps: 4–12
- Houses, trampoline arenas, and races: 2–12

These recommendations do not block custom selection.

### 8. Scoring and progression economy

Host-authored results remain the progression source. Full knockouts, grabs, wins, and survival time always count toward lifetime statistics and missions.

To keep long custom Knockout rooms from out-earning every other mode:

- Coin reward counts at most 6 KOs per completed match.
- Drop XP counts at most 8 KOs per completed match.
- Grab XP counts at most 6 grabs per completed match.
- Hide survival XP retains its existing 40 XP cap.

Base match/win rewards and shop prices remain compatible with existing profiles.

### 9. Compatibility and validation contract

- Save profile schema remains V2-compatible.
- Existing map IDs, mode IDs, unlock IDs, and cosmetic prices are unchanged.
- Normal solo and LAN call the same combat, bot-team, scoring, and result paths.
- Network clients cannot directly award hits, catches, KOs, pickups, progression, or match results.
- `tests/balance_v94_test.tscn` validates deterministic scaling, team allocation, spawn spread, combat bounds, and economy caps.
- `tests/test_v94_balance_invariants.py` protects integration and authority boundaries.

---

## 13. V9.4 Balance Release Notes (English)

<!-- Merged from V9_4_BALANCE_RELEASE_NOTES.md -->


V9.4 is a game-wide balance and integration release built for the same goal in solo and LAN: **approachable party fun with competitive counterplay**.

### Highlights

- Normal solo FFA now uses the same elimination, scoring, rewards, and progression rules as LAN. Competitive solo always includes at least one opponent; dedicated practice remains separate.
- Combat has shorter readable reach, lower peak launch force, clearer charged-attack commitment, a bounded dash, faster failed-grab release, and a four-tap escape with RPC spam protection.
- Host validation now also checks the submitted attack cone. Power-up collection RPCs are requests only; the host rechecks ownership, life state, item validity, and distance.
- Easy, Medium, and Hard bots now scale through perception, reaction, accuracy, movement, hazard response, and decision quality. Hard no longer receives hidden H&S coordinates or instant perfect attacks.
- Hide and Seek now defaults to a 15-second setup plus a 180-second seek phase, uses roughly one seeker per four players, and gives disguised players fair stationary concealment.
- Knockout and Trampoline default to 105 seconds. Knockout's mercy target scales with population and custom duration; Trampoline remains a full timed score race.
- Arena events and power-ups scale from 2 to 12 participants. Small/endgame fights receive more breathing room, events are shorter and gentler, and no new pickup appears during the final ten seconds.
- Giant Fist is reduced to 1.65×, Speed Star and Spring Boots are moderated, Magnet control is reduced, and pickup locations avoid active players and other items.
- Sudden Death starts in the final 20%, preserves more playable floor, and scales collapse pressure by population.
- Two-player and four-player matches now use the full authored spawn ring instead of adjacent slots. Every map has an advisory population range without blocking custom rooms.
- Full action statistics and missions remain uncapped, while repeatable KO/grab currency and XP have generous anti-farm caps so all modes progress competitively.

### Compatibility

- Save Profile V2 remains compatible.
- Map IDs, mode IDs, unlock IDs, cosmetics, prices, and host-authoritative result snapshots are preserved.
- Project version: `9.4.0`; Android version code: `12`.

See section 12 of this report for the complete numeric specification and authority contract.

---

## 14. V9.4 Balance Release Notes (Arabic)

<!-- Merged from V9_4_BALANCE_RELEASE_NOTES_AR.md -->


الإصدار V9.4 يعيد موازنة اللعبة بالكامل بهدف واحد في اللعب الفردي وLAN: **تجربة ممتعة وسهلة الدخول، لكنها تكافئ المهارة والمنافسة**.

### أهم التغييرات

- طور FFA الفردي العادي أصبح يستخدم نفس قواعد الإقصاء والنقاط والمكافآت والتقدم الموجودة في LAN. أي مباراة فردية تنافسية تحتوي على خصم واحد على الأقل، بينما يظل التدريب طوراً منفصلاً.
- تم تقليل مدى الضرب والسحب والقوة القصوى، وزيادة وضوح مخاطرة شحن الضربة، وضبط الاندفاع، وتسريع إنهاء السحب الفاشل، وجعل الهروب من الحمل بأربع ضغطات مع حماية من سبام RPC.
- المضيف يتحقق الآن أيضاً من اتجاه مخروط الهجوم. طلب التقاط الـPower-up لا يمنح العنصر مباشرة؛ المضيف يعيد فحص الملكية والحياة وصحة العنصر والمسافة.
- صعوبات البوت Easy وMedium وHard تختلف الآن في الإدراك وزمن الاستجابة والدقة والحركة وتجنب المخاطر وجودة القرار. بوت Hard لم يعد يعرف إحداثيات اللاعبين المخفيين في Hide and Seek ولا ينفذ هجوماً مثالياً فورياً.
- Hide and Seek يبدأ افتراضياً بـ15 ثانية للاختباء ثم 180 ثانية للبحث، مع باحث واحد تقريباً لكل أربعة لاعبين، وإخفاء عادل للاعب المتنكر الساكن.
- Knockout وTrampoline مدتهما الافتراضية 105 ثوانٍ. هدف Knockout المبكر يتدرج حسب عدد اللاعبين والمدة المخصصة، بينما يظل Trampoline سباق نقاط حتى نهاية الوقت.
- أحداث الساحة والـPower-ups تتدرج من لاعبين إلى 12 لاعباً. المواجهات الصغيرة ونهاية الجولة تحصل على وقت هادئ أكبر، ولا يظهر عنصر جديد في آخر عشر ثوانٍ.
- Giant Fist أصبح ×1.65، وتم تهدئة Speed Star وSpring Boots وMagnet، كما لا تظهر العناصر مباشرة تحت اللاعبين أو بجوار عنصر آخر.
- Sudden Death يبدأ في آخر 20% من الجولة، ويحافظ على أرض قابلة للعب أكثر، ويزيد ضغط الانهيار حسب عدد اللاعبين.
- مباريات لاعبين أو أربعة لاعبين تستخدم الآن كامل نقاط البداية المصممة بدلاً من نقاط متجاورة. لكل خريطة نطاق لاعبين مقترح من دون منع الغرف المخصصة.
- إحصاءات الأفعال والمهام تسجل القيمة كاملة، مع حدود سخية فقط لمكافآت XP والعملات القابلة للتكرار لمنع استغلال غرف Knockout الطويلة.

### التوافق

- ملفات الحفظ Profile V2 متوافقة.
- لم تتغير معرفات الخرائط أو الأطوار أو الفتح أو العناصر التجميلية أو الأسعار، وظلت نتائج المضيف الموثوقة كما هي.
- إصدار المشروع: `9.4.0`، ورمز إصدار Android: `12`.

راجع القسم 12 من هذا التقرير للاطلاع على القيم الرقمية الكاملة وعقد صلاحيات المضيف.

---

## 15. V9.5 Motion, Contact and Android (English)

<!-- Merged from V9_5_MOTION_ANDROID_RELEASE_NOTES.md -->


V9.5 keeps the balanced, fun and competitive V9.4 foundation while improving character motion, physical contact and Android delivery. Solo and LAN use the same gameplay rules.

### Character motion

- Water now uses dedicated `swim` and `swim_dash` full-body states.
- Swimming has alternating arm strokes and opposite-phase flutter kicks instead of reusing a floating/falling pose.
- Dash is selected from an explicit replicated gameplay bit, not guessed from speed.
- Ground Dash is an asymmetric shoulder-first lunge with a planted, readable silhouette.
- Air Dash keeps a stable shoulder-led shape and does not cycle running/swimming legs.
- Normal gravity stays fully active during an airborne Dash.
- Dash and water state replicate in the existing compact LAN animation word.

### Physical interaction and competitive rules

- Walking decisively into an opponent in a brawler stage causes a medium horizontal displacement and short visible shake/reaction.
- The host validates body contact mode, teams, life/held state, respawn protection, range, height, line of sight, speed, approach direction and pair cooldown.
- Hide remains non-combat apart from its existing catch/hug objective interaction.
- Race and Swim tournament stages reject arm combat and body shoves.
- FFA, Teams, Knockout and Trampoline retain charged punches, grabs, carries and launches.

### Android

- App ID: `com.lastonefalls.game`
- Version name: `9.5.0`
- Version code: `13`
- Minimum Android API: 24
- Target Android API: 36
- Architectures: ARMv7 and ARM64
- The release APK and Google Play AAB are signed with the private V9.5 release/upload key delivered separately from the public source archive.

### Validation

The final release is checked with Python/static tests, Godot parser/import, command-authority and balance scenes, rendered animation coverage, two-process ENet integration, APK signature/alignment/package inspection and AAB signature/manifest inspection. A physical Android device was not available in the build environment, so on-device smoke testing remains recommended before store rollout.

---

## 16. V9.5 Motion, Contact and Android (Arabic)

<!-- Merged from V9_5_MOTION_ANDROID_RELEASE_NOTES_AR.md -->


يحافظ الإصدار V9.5 على أساس V9.4 المتوازن والممتع والتنافسي، مع تحسين حركة الشخصيات والاحتكاك الجسدي وتسليم نسخة أندرويد. القواعد نفسها مطبّقة في اللعب الفردي وLAN.

### حركة الشخصية

- للماء حالتا حركة كاملتا الجسم: `swim` و`swim_dash`.
- السباحة تستخدم ضربات ذراعين متبادلة ورفسات رجلين متعاكسة بدلاً من وضع السقوط أو الطفو.
- حالة الاندفاع تأتي من حالة لعب صريحة ومتزامنة، وليست تخميناً من السرعة.
- الاندفاع على الأرض أصبح اندفاعة غير متماثلة تقودها الكتف بصورة واضحة وثابتة.
- الاندفاع في الهواء يحافظ على هيئة ثابتة تقودها الكتف ولا يكرر حركة الجري أو السباحة.
- الجاذبية العادية تبقى فعالة بالكامل أثناء الاندفاع في الهواء.
- حالتا الاندفاع والماء تنتقلان عبر كلمة حركة LAN المدمجة الموجودة.

### الاحتكاك والقواعد التنافسية

- الاصطدام المقصود بالخصم أثناء الحركة في ساحات القتال يسبب إزاحة أفقية متوسطة مع اهتزاز/رد فعل قصير وواضح.
- المضيف يتحقق من النمط والفِرق والحياة وحالة الحمل وحماية إعادة الظهور والمسافة والارتفاع وخط الرؤية والسرعة واتجاه الاقتراب وفترة التهدئة.
- نمط الاختباء يبقى بلا قتال، مع بقاء تفاعل الإمساك/العناق الخاص بهدف النمط.
- مرحلتا السباق والسباحة تمنعان ضربات الذراع والدفع الجسدي.
- أنماط FFA والفِرق وKnockout وTrampoline تحتفظ باللكم المشحون والإمساك والحمل والرمي.

### أندرويد

- معرّف التطبيق: `com.lastonefalls.game`
- اسم الإصدار: `9.5.0`
- رمز الإصدار: `13`
- أقل API: 24
- API المستهدف: 36
- المعماريات: ARMv7 وARM64
- ملف APK النهائي وملف AAB الخاص بمتجر Google Play موقّعان بمفتاح الإصدار/الرفع الخاص بـV9.5، ويُسلَّم المفتاح منفصلاً عن حزمة المصدر العامة.

### التحقق

يُفحص الإصدار النهائي باختبارات Python والفحص الساكن، واستيراد/تحليل Godot، واختبارات صلاحيات الأوامر والتوازن، واختبارات الحركة مع العرض، وتكامل ENet بعمليتين، والتحقق من توقيع ومحاذاة وحزمة APK، وتوقيع وبيانات AAB. لم يتوفر جهاز أندرويد فعلي في بيئة البناء، لذلك يوصى باختبار تشغيل سريع على جهاز حقيقي قبل النشر في المتجر.

---

## 17. V9.5 Release Validation Report

<!-- Merged from V9_5_RELEASE_VALIDATION_REPORT.md -->


**Release:** 9.5.0  
**Android version code:** 13  
**Package:** `com.lastonefalls.game`  
**Validation environment:** Godot 4.7 stable, JDK 17, Android SDK 36, Bundletool 1.18.2

### Gameplay and source validation

- Python test suite: **266 passed**
- Godot static checker: **0 errors, 2 known dynamic-resource warnings in 92 scripts**
- Godot runtime scenes: **40/40 passed**
  - ordinary headless matrix: 34/34
  - rendered animation validation: passed
  - focused command-rules and balance scenes: passed
  - four real multiprocess ENet suites: passed
  - fresh-process progression persistence: passed
- Godot import/parser validation: passed with no script parse or compile errors

### Android release validation

#### Standalone APK

- File: `Last_One_Falls_V9_5_Android_Release.apk`
- Size: **95,152,946 bytes**
- SHA-256: `0d3cdde41a5b011bc600ee4d7295aaa590df94632f3a5e35922c387746caaa6c`
- ZIP integrity: passed
- APK alignment: passed
- APK Signature Scheme v2: passed
- APK Signature Scheme v3: passed
- Package/version: `com.lastonefalls.game`, code 13, name 9.5.0
- SDK range: minimum 24, target 36
- Architectures: ARMv7 (`armeabi-v7a`) and ARM64 (`arm64-v8a`)
- Launcher MAIN/LAUNCHER activity: present and exported
- Exported game data and compiled gameplay scripts: present

Android's resource-inspection tool emits one non-fatal warning about an orphaned optional `themed_icon` resource path in the stock APK export template. The regular and adaptive launcher icons are present, and the launcher manifest is valid.

#### Google Play App Bundle

- File: `Last_One_Falls_V9_5_Google_Play.aab`
- Size: **85,355,847 bytes**
- SHA-256: `0c43f8e3420c275eedd2235e345e4f55cbac0b47b879b5b44665b6e3a5ebfd1f`
- ZIP integrity: passed
- Bundletool validation: passed
- Package/version/SDK/launcher metadata: passed
- Architectures: ARMv7 and ARM64
- Install-time game asset pack: present
- Bundletool APK-set generation: passed; **89 generated APK components** passed signature and ZIP-integrity verification

#### Signing identity

Both deliverables use the same release identity:

- Subject: `CN=Last One Falls Android Release, O=Last One Falls, C=EG`
- Key: 4096-bit RSA
- Certificate SHA-256: `36:9D:B1:83:8D:3D:14:6F:5A:F4:58:24:4F:8F:5F:4B:3D:CC:7C:C9:3F:C3:E5:9B:F2:F5:86:19:1B:4C:DB:F9`

The private signing key and credentials are intentionally excluded from every public package.

### Scope note

No physical Android device was available in the validation environment. Installation metadata, bundle-to-APK generation, package contents, alignment, signatures, and launcher declarations were validated with Android tooling; physical-device installation and play-testing remain the final external smoke test.

---

## 18. V9.6 Creative Edition

<!-- Merged from V9_6_CREATIVE_EDITION_RELEASE_NOTES.md -->


### Player-facing additions

- **Smart Quick Play:** one tap creates a valid surprise match from unlocked modes/maps, chooses a suitable field size and adapts bot difficulty to demonstrated experience.
- **Accessibility & Comfort:** reduced motion/no flashing, high-contrast interface, colour-independent team markers and adaptive performance protection.
- **Personal Match Moment:** each competitive result screen highlights one real achievement from the completed round—champion, knockouts, hits, grabs or dodges.
- **Colour-independent teams:** world nameplates and HUD rows can display compact team text markers in addition to colour and team rings.

### Technical improvements

- Runtime adaptive quality uses slow hysteresis: sustained low FPS lowers only live 3D resolution; sustained recovery restores detail. Saved graphics choices are never changed.
- Reduced-motion mode disables menu introduction/drift/button squash, camera trauma, FOV kicks, hit freeze, timer flashing, HUD emphasis motion and rank-up bursts while keeping readable static feedback.
- Toggling reduced motion during the menu intro immediately cancels active motion and restores a stable static layout.
- Smart Quick Play is deterministic for a supplied seed, enabling exact reproduction in tests and bug reports.
- Release metadata advanced to version 9.6.0 / Android code 14.

### Android release

- Exported with the official Godot 4.7 templates through Godot's complete Android pipeline.
- Package: `com.lastonefalls.game`.
- Target SDK: 36.
- Architectures: ARMv7 and ARM64.
- Release signing, 16 KiB page-aware alignment, archive integrity and package metadata were independently verified.
- No private signing key or credential is included in the source package.

### Compatibility

- Existing profiles and settings remain compatible; new settings receive safe defaults.
- Existing LAN protocol, combat authority, map IDs, mode IDs and save schema are not replaced.
- The 9.4 balance constants and 9.5 motion/network fixes remain intact.

### Validation boundary

Automated source, runtime, rendered-animation, multiprocess network and APK checks passed. Physical-device installation/thermal testing and Play Console review remain unexecuted because no device or store access was available.

---

## 19. V9.6.1 Cleanup Revision

<!-- Merged from V9_6_1_CLEANUP_RELEASE_NOTES.md -->


This revision is intentionally limited to map availability, initial match placement, and existing shoulder-contact behavior. It adds no new game mode, map, control, power-up, or broad balance pass.

### Cleanup changes

- Removed `Tiles` (ID 2), `Mini Tiles` (ID 18), and `Vanishing Floor` (ID 24) from map pickers, progression-facing rewards, Smart Quick Play, automatic rotation, LAN selection, and Classic tournament rotation.
- Preserved all three historical IDs, map catalog entries, preview assets, localization keys, and builders. Legacy saved/configured selections fall back to a compatible active map rather than being renumbered or deleted.
- Replaced the retired Classic floor stages with existing active arenas: Cloud Arena opens the tournament and Mini Ring hosts the final.
- Corrected initial match placement by waiting for floor collision to be ready, projecting starts onto non-falling support, keeping players apart, avoiding starting hazard overlaps, and assigning explicit inward/route-facing directions.
- Corrected large bot-lobby starts by interpolating unique positions when a map has fewer authored points than participants.
- Refined the existing host-authoritative enemy-only body contact into a light frontal shoulder shove.
- Added distinct shoulder brace and recoil poses for both participants. Shoulder contact no longer reuses the punch hit/tumble animation.

### Compatibility

- Save and network map indices remain unchanged: the catalog still contains IDs 0–25.
- Existing profiles may retain retired map keys; those keys are ignored by active selectors.
- Android package remains `com.lastonefalls.game`.
- Version: 9.6.1; Android version code: 15.

---

## 20. V9.7.0 Mobile Flow (English)

<!-- Merged from V9_7_0_MOBILE_FLOW_RELEASE_NOTES.md -->


Version 9.7.0 is a player-facing control, readability, and visual-comfort pass built on the validated 9.6.1 cleanup revision.

### Mobile controls

- Rebuilt the four action controls as a radius-aware 2×2 thumb cluster. Jump, Punch, Grab, and Dash keep a visible gap at both 1280×720 and compact 640×360 layouts.
- Every action uses one exact circular hit region. Hit regions do not overlap, and a point in the gap between two buttons triggers neither one.
- Touch ownership is captured on press. Dragging across another button cannot transfer the finger, press the neighbour, or animate it.
- Press, denied-input, charge, and cooldown feedback are independent. Only the touched action moves or highlights.
- Replaced icon-obscuring cooldown sectors with outer progress rings.
- Gameplay presses can no longer become accidental layout edits. Control positions and sizes remain customizable through **Settings → Edit controls**, where an overlapping move is rejected rather than pushing a neighbour.
- Added a smoothstep joystick response: the centre offers a precise walking band while the outer rim still reaches full running speed.
- Preserved left-handed swapping, safe-area clamping, haptics, per-control scale/position saves, and recommended touch-target sizing.

### Readability and visual comfort

- Name cards now use a bounded fixed screen size, so nearby opponents cannot cover a large part of the playfield while distant names remain readable.
- Reduced the day colour grade from the previous high saturation/contrast values while retaining the cartoon identity.
- Reduced lava/toxic emission and hazard-light intensity to avoid large clipped regions on night maps.
- Recoloured decorative hazard pillars by environment: violet/amber for lava, blue for water, and green for toxic pools. Bright caps and independent collars keep them legible against dark skies.
- Updated English and Arabic help text to explain the separate Punch/Grab buttons and the dedicated controls editor.

### Inherited 9.6.1 gameplay cleanup

- Retired map IDs 2, 18, and 24 remain catalogued for save/network compatibility but are excluded from active selection.
- Classic uses active stages `[0, 23, 25, 1]`.
- Initial spawn projection, clearance checks, deterministic population spread, and inward/route-facing starts remain active.
- Enemy-only host-authoritative shoulder contact retains its dedicated brace/recoil reactions.
- Countdown and pre-playing input queues remain guarded.

### Compatibility

- Godot: 4.7 stable.
- Game version: 9.7.0.
- Android version code: 16.
- Android package: `com.lastonefalls.game`.
- Android architectures: ARMv7 and ARM64.
- Existing settings and profile keys remain compatible.
- No private signing material is included.

### Evidence

Rendered screenshots are included in `validation_evidence/`. Full reproducible results are in section 22 of this report.

---

## 21. V9.7.0 Mobile Flow (Arabic)

<!-- Merged from V9_7_0_MOBILE_FLOW_RELEASE_NOTES_AR.md -->


الإصدار 9.7.0 هو مراجعة من منظور اللاعب للتحكم، ووضوح الشاشة، وراحة الألوان، ومبني فوق إصلاحات 9.6.1.

### أزرار الهاتف

- إعادة ترتيب أزرار القفز واللكمة والإمساك والاندفاع في مجموعة 2×2 مريحة للإبهام، مع فراغ واضح بينها في دقة 1280×720 وحتى 640×360.
- لكل زر دائرة لمس مستقلة تماماً. مناطق اللمس لا تتداخل، واللمس في الفراغ بين زرين لا يشغّل أيّاً منهما.
- الإصبع يظل مملوكاً للزر الذي بدأ عليه؛ سحب الإصبع فوق زر آخر لا ينقل اللمسة إليه ولا يحرّكه أو يرفعه.
- حركة الضغط، وإشارة الرفض، وشحن الضربة، ومؤشر الانتظار أصبحت مستقلة لكل زر. الزر المضغوط وحده يتفاعل.
- استبدال التعتيم الذي كان يغطي الرمز بحلقة انتظار خارجية واضحة.
- الضغط أثناء المباراة لم يعد يغيّر مكان الأزرار بالخطأ. التعديل أصبح صريحاً من **الإعدادات ← تعديل الأزرار**، وأي محاولة لتداخل زرين تُرفض بدلاً من دفع زر مجاور.
- إضافة استجابة ناعمة لعصا التحكم: حركة دقيقة قرب المنتصف وسرعة كاملة عند الحافة.
- الحفاظ على تبديل اليمين واليسار، واحترام حواف الشاشة الآمنة، والاهتزاز، وحفظ مكان وحجم كل زر بشكل مستقل.

### الوضوح وراحة العين

- بطاقات أسماء اللاعبين لها الآن حجم ثابت ومحدود على الشاشة؛ اللاعب القريب لا يحجب مساحة كبيرة، والاسم البعيد يظل مقروءاً.
- تخفيف التشبع والتباين الزائدين مع الحفاظ على الطابع الكرتوني الملون.
- تخفيف وهج الحمم والسائل السام وإضاءة الخطر، خصوصاً في الخرائط الليلية.
- تغيير ألوان أعمدة الخلفية حسب البيئة: بنفسجي/برتقالي للحمم، أزرق للماء، وأخضر للسائل السام، مع حواف وقمم مضيئة وواضحة.
- تحديث شرح التحكم بالإنجليزية والعربية ليوضح أن اللكمة والإمساك لهما زران منفصلان وأن تعديل التخطيط يتم من الإعدادات.

### إصلاحات 9.6.1 المحفوظة

- أرقام الخرائط 2 و18 و24 باقية للتوافق مع الحفظ والشبكة، لكنها غير متاحة في الاختيار النشط.
- مراحل الكلاسيك النشطة هي `[0, 23, 25, 1]`.
- حماية أماكن البداية، وفحص الفراغ، وتوزيع اللاعبين، واتجاههم الصحيح ما زالت مفعّلة.
- احتكاك الكتف بين الخصوم فقط ما زال يخضع للهوست وله حركات استعداد وارتداد مستقلة.
- حماية العد التنازلي من مدخلات اللعب المبكرة ما زالت مفعّلة.

### التوافق

- Godot 4.7 stable.
- نسخة اللعبة: 9.7.0.
- Android version code: 16.
- الحزمة: `com.lastonefalls.game`.
- المعماريات: ARMv7 وARM64.
- لا توجد مفاتيح توقيع خاصة داخل المشروع.

صور الاختبار الحقيقية من Godot موجودة في `validation_evidence/`، والتقرير الكامل في القسم 22 من هذا التقرير.

---

## 22. V9.7.0 Validation Report

<!-- Merged from V9_7_0_VALIDATION_REPORT.md -->


Validation date: 2026-11-18  
Engine: Godot 4.7 stable (`4.7.stable.official.5b4e0cb0f`)  
Target source package: `Last_One_Falls_V9_7_0_Source.zip`

### Result summary

| Layer | Result |
|---|---:|
| Python source invariants | **278 passed** |
| Static project check | **0 errors, 2 known dynamic-path warnings** |
| Godot editor import / script parse | **Passed** |
| Direct Godot headless scenes | **35/35 passed** |
| Compact mobile-control runtime test | **Passed, 0 failures** |
| Touch tutorial player-flow test | **Passed, 0 failures** |
| Rendered animation suite | **Passed, 0 failures; 26 PNG frames** |
| Two-process ENet gameplay | **Host and client passed** |
| Two-process colour/detail replication | **Host and client passed** |
| Two-process race respawn | **Host and client passed** |
| Three-process registration/capacity | **All three roles passed** |
| Fresh-process profile persistence | **Write/read passed** |
| Real-render UI captures | **1280×720 normal/pressed and 640×360 compact passed** |

### Commands and evidence

#### Source invariants

```bash
python3 -m pytest -q
```

Result: `278 passed in 0.42s`.

#### Static source/path/locale checks

```bash
python3 tools/static_check.py
```

Result: `0 error(s), 2 warning(s) in 94 scripts`.

The two warnings are the known dynamic prefixes `res://assets/maps/map_` and `res://assets/ranks/rank_`; their concrete assets are covered by map/rank tests.

#### Godot import and parsing

```bash
godot --headless --path . --editor --quit
```

The project imported and all scripts parsed successfully. The sandbox did not contain Android build-tools, so APK export was not part of this source-package validation.

#### Direct runtime suite

Thirty-five independent Godot test scenes passed in isolated user-data directories, including smoke, all active maps/modes, command authority, shoulder contact, progression, quality tiers, shaders, Arabic UI, compact controls, tutorial touch, performance, and audio runtime.

Result: `DIRECT_SUITE_FINAL scenes=35 failures=0`.

#### Rendered player/animation suite

```bash
xvfb-run -a godot --path . --rendering-driver opengl3 \
  res://tests/animation_visual_test.tscn
```

Result: 0 failures and 26 rendered PNG frames. It exercised idle, walk, run, jump/fall/land, grab, bounded lift, carry, throw preparation/release/follow-through, victim flight, and recovery.

#### Real ENet and persistence

The real multiprocess suite ran separate Godot processes over loopback ENet and passed:

- normal host/client lobby, arena, position replication, shoulder contact, punch, elimination, results, return, and shutdown;
- character colour/detail replication;
- race owner respawn and fall-latch reset;
- accepted/rejected registration at capacity across three processes;
- profile write in one process and load in a fresh process.

Result: `MULTIPROCESS_SUITE failures=0`.

### Mobile-control acceptance checks

The runtime and source tests verify all of the following:

1. Jump, Punch, Grab, and Dash use exact circular hit regions.
2. Every pair of action circles has positive separation at compact resolution.
3. A touch in the gap between two buttons triggers no action.
4. Dragging a captured finger over a neighbour cannot transfer ownership.
5. Press feedback appears on only the owning control.
6. Denied attack feedback targets only the last touched Punch/Grab button.
7. Cooldowns render as outer progress rings and do not cover the icon.
8. Gameplay holds never become accidental layout edits.
9. The explicit editor modifies one control only and rejects overlap.
10. Left-handed swapping preserves correct hit mapping.
11. The smallest Dash target retains the recommended touch diameter.
12. Joystick response provides a smooth precision band and reaches full movement at the rim.

### Rendered UX review

`tools/ui_capture.tscn` rendered the actual project at:

- 1280×720 default controls;
- 1280×720 with Jump held;
- 640×360 compact controls;
- 1280×720 live arena HUD.

The selected captures are included under `validation_evidence/`. Comparing normal and pressed captures confirms that Jump alone travels/highlights; Punch, Grab, and Dash remain stationary. The compact capture retains visible gaps. The arena capture shows fixed-size name cards and the revised colour-banded pillars.

### Packaging and privacy

- `MANIFEST_SHA256.txt` records every packaged project file except the manifest itself.
- The final ZIP is verified against that manifest and receives a separate `.sha256` sidecar.
- `.godot`, generated caches, external test logs, temporary homes, tool binaries, and private Android signing material are excluded.
- `/home/user/LastOneFalls_Android_Signing_PRIVATE` is not part of the project tree and must never be distributed.

### Honest limitation

No physical Android phone was attached to the sandbox. Touch behavior was exercised through Godot screen-touch events and rendered phone-sized viewports, including real multitouch ownership logic, but device-specific notch geometry, OEM haptic strength, thermal throttling, and physical thumb comfort still require a final two-phone hardware pass before store publication.

---

## 23. V9.8.0 Gameplay Corrections (English)

<!-- Merged from V9_8_0_GAMEPLAY_CORRECTIONS_RELEASE_NOTES.md -->


This source release supersedes 9.7.0 and directly addresses the latest mobile, hide-and-seek, trampoline and arena-floor playtest feedback.

### Mobile controls

- The first free touch anywhere below the HUD now acquires the floating movement stick; movement is no longer gated to a hidden 45% side region.
- A second free touch owns camera look, while action buttons continue to capture their own fingers until release.
- Punch and Grab now have separate touch owners, timers, release charges, queues and charge rings. Releasing or consuming one cannot reset, charge or fire the other.
- Cooldown feedback is shown on the selected attack only, preserving clear per-button feedback.
- English and Arabic help/tutorial text now explains the movement-first multitouch behavior.

### Hide-and-seek

- Spawn support rays now begin only 0.75 m above the authored root and reject support materially above it; they can no longer enter a sealed room from above and select the roof.
- Ceilings are explicitly marked as spawn-blocking overhead support.
- Indoor fallback points use a room-local 4×4 lattice instead of scaling toward world origin. Even crowded seeker groups remain on clear floor inside authored rooms.
- Every room receives an independent colour identity, upper-wall colour band, four-block code and large directional floor-bar pattern. Repeated room types no longer share the same navigation silhouette.

### Trampoline parkour

All five trampoline-only maps now build a combat route from a broad spring hub to a collidable mountain summit:

- spaced bounce gaps and split combat pads;
- three deliberate climb blocks;
- a real sloped slide with matching visible/collision transforms;
- a recovery spring;
- exposed mountain-climb ledges and a summit trampoline/beacon.

Punch, Grab, knockback, timed KO scoring and respawns remain active throughout trampoline mode. These parkour builders are not used by normal, hide-and-seek or race maps.

### Unified arena floors

- Circular shrinking arenas now use one coherent photographic annulus/cylinder surface at exact level `y=0`.
- The square checker overlay clipped into circular floors has been removed completely.
- Every shrinking tier shares the same top material and elevation; removing outer tiers does not expose raised decorative plates or uneven visual bands.
- Square tiered stages follow the same level/coherent-surface rule.

### Release metadata

- Game version: **9.8.0**
- Android version code: **17**
- Package ID remains `com.lastonefalls.game`
- Android architectures remain ARMv7 and ARM64

### Validation summary

- Python invariants: **285 passed**
- Static checks: **0 errors**, 2 known dynamic asset-prefix warnings
- Godot 4.7 editor import/script parse: **passed**
- Direct Godot runtime suite: **36/36 passed**
- V9.8 correction runtime test: all hide spawns, all five trampoline routes and level floor tiers passed
- Rendered animation suite: **0 failures**, 26 PNG frames
- Multiprocess ENet and fresh-process persistence suites: **passed**
- Real correction renders: `validation_evidence_v980/`

No physical Android device was attached to the build environment. Runtime multitouch behavior was exercised with real Godot screen-touch paths at compact and standard viewport sizes, but final thumb comfort, OEM haptics and notch behavior should still receive a two-phone hardware pass.

---

## 24. V9.8.0 Gameplay Corrections (Arabic)

<!-- Merged from V9_8_0_GAMEPLAY_CORRECTIONS_RELEASE_NOTES_AR.md -->


الإصدار ده بيحل ملاحظات التجربة الأخيرة الخاصة بتحكم الموبايل والغميضة وطور الترامبولين وأرضيات الحلبات.

### تحكم الموبايل

- أول لمسة فاضية تحت واجهة اللعب بتشغّل عصا الحركة العائمة في مكان الصباع؛ الحركة مبقتش محصورة في 45٪ مخفية من الشاشة.
- الصباع الفاضي الثاني بيتحكم في الكاميرا، وكل زر حركة يحتفظ بصباعه لحد ما يترفع.
- اللكمة والإمساك بقوا منفصلين بالكامل: لكل زر صباع ومؤقت وشحنة وطابور ورسم خاص به. رفع زر أو استهلاك شحنته مش بيشغّل أو يصفر الزر الثاني.
- مؤشر الانتظار بيظهر على الهجوم المختار فقط.
- تعليمات العربي والإنجليزي اتحدثت لشرح التحكم الجديد.

### الغميضة

- شعاع تحديد أرضية البداية بيبدأ فوق النقطة المكتوبة بـ0.75 متر فقط، ومش ممكن يلمس سقف المبنى من فوق.
- الأسقف متعلمة صراحة كدعم علوي ممنوع للبداية.
- نقاط الاحتياط داخل البيوت بقت شبكة محلية 4×4 داخل نفس الغرفة بدل التحرك ناحية مركز العالم؛ حتى مجموعة الدوّارين المزدحمة بتبدأ على أرض فاضية جوه الغرف.
- كل غرفة لها لون مستقل وشريط حائط وكود من أربع بلوكات ونقش أرضي كبير باتجاه مختلف. الغرف المتكررة مبقتش شبه بعضها في التنقل.

### باركور الترامبولين

كل خرائط الترامبولين الخمسة فيها دلوقتي طريق قتال من منصة بداية واسعة لحد قمة جبل حقيقية:

- فجوات نط ومنصات قتال متفرعة؛
- ثلاث درجات تسلق متباعدة؛
- زحلوقة مائلة فعلية وشكلها مطابق للتصادم؛
- ترامبولين إنقاذ؛
- حواف تسلق خارج الجبل وترامبولين وعَلَم فوق القمة.

اللكم والإمساك والدفع والنوك آوت والرجوع بعد السقوط شغالين على الطريق كله. الباركور ده حصري لطور الترامبولين ومش بيتبني في الأوضاع الثانية.

### أرضيات الحلبة الموحدة

- الحلبات الدائرية اللي بتصغر بقت سطح دائري واحد متماسك وعلى مستوى `y=0` بالضبط.
- اتشال نهائياً شكل المربعات المقصوصة جوه الدائرة.
- كل أجزاء الأرضية اللي بتتكسر لها نفس الخامة ونفس الارتفاع، من غير ألواح مرتفعة أو حواف مزعجة بعد التصغير.
- الحلبات المربعة المتدرجة بتتبع نفس قاعدة الراحة والاستواء.

### بيانات الإصدار

- نسخة اللعبة: **9.8.0**
- كود أندرويد: **17**
- اسم الحزمة ثابت: `com.lastonefalls.game`
- المعماريات: ARMv7 وARM64

### ملخص الاختبارات

- اختبارات Python: **285 ناجح**
- الفحص الثابت: **0 أخطاء** وتحذيران معروفان لمسارات ملفات ديناميكية
- استيراد وتحليل Godot 4.7: **ناجح**
- اختبارات Godot المباشرة: **36/36 ناجح**
- اختبار إصلاحات 9.8: بدايات كل خرائط الغميضة، طرق الترامبولين الخمسة، واستواء الأرضيات نجحوا
- اختبار الأنيميشن المصور: **0 فشل** و26 صورة
- اختبارات ENet متعددة العمليات وحفظ البروفايل: **ناجحة**
- صور إثبات حقيقية: `validation_evidence_v980/`

مفيش موبايل أندرويد حقيقي متوصل ببيئة البناء. اختبارات اللمس شغلت مسارات Godot الفعلية على مقاسات شاشة موبايل، لكن راحة الصباع والاهتزاز والنوتش محتاجين تجربة أخيرة على موبايلين حقيقيين.

---

## 25. V9.8.0 Validation Report

<!-- Merged from V9_8_0_VALIDATION_REPORT.md -->


**Release:** 9.8.0  
**Android version code:** 17  
**Validation date:** 2026-11-18  
**Engine:** Godot `4.7.stable.official.5b4e0cb0f`  
**Result:** **PASS — source release candidate**

### 1. Requested correction matrix

| Playtest requirement | Implementation | Runtime/static proof | Result |
|---|---|---|---|
| Movement works without finding a special zone | The first free gameplay touch below the HUD is movement (`_acquire_general_touch`); floating stick origin follows the finger | `touch_controls_compact_test.tscn`: anywhere movement and ownership | PASS |
| Punch/Grab do not act like linked piano keys | Separate button touch indices, charge timers, release charges, queues and rings; simultaneous ownership is valid | Compact touch runtime: independent simultaneous charge/release, cleanup and no overlap | PASS |
| Hide players begin inside rooms, never above buildings | Low-origin support cast, overhead-blocker rejection and room-local collision-safe lattice recovery | `gameplay_corrections_v98_test.tscn`: authored and real reserved spawns on maps 5/6 remain in room interiors | PASS |
| Hide rooms need distinct colours and navigation landmarks | Deterministic room palette, wall band, four-block code and directional floor bars | Runtime verifies non-repeating identity/landmark construction; real render in `validation_evidence_v980/hide_room_identities.png` | PASS |
| Trampoline-only combat parkour toward a mountain | Five trampoline maps receive a spaced hub, bounce route, climb blocks, slide, mountain ledges, recovery spring and summit | Runtime validates all five routes, slide collision, summit destination, exposed ledges and exclusivity | PASS |
| Normal floor must be level and visually coherent | Removed quarter/checker overlays; authored annular/circular or coherent square top surfaces | Runtime confirms normal mode has no trampoline parkour and every shrink collision section is exactly level | PASS |
| Remaining floor stays comfortable while shrinking | All shrink tiers share one material family and identical top elevation | Runtime recursively inspects tier collision y-values; sudden-death tests pass | PASS |

### 2. Automated validation

#### Python invariants

Command: `python3 -m pytest -q`  
Result: **285 passed in 0.65s**

The suite covers release metadata, mobile ownership semantics, map construction, spawn safeguards, floor geometry, modes, translations, resources and packaging invariants.

#### Static project scan

Command: `python3 tools/static_check.py`  
Result: **0 errors, 2 warnings in 96 scripts**

The two warnings are known dynamic filename prefixes rather than missing fixed resources:

- `res://assets/maps/map_`
- `res://assets/ranks/rank_`

#### Godot editor/import scan

Command: `godot --headless --editor --path . --quit`  
Result: **exit 0**, with no script parse, compile or resource errors.

#### Direct Godot runtime suite

A clean aggregate run executed every standalone test scene except the six scenes that require a renderer, companion process or explicit write/read arguments.  
Result: **36/36 passed** (`DIRECT_SUITE_FINAL scenes=36 failures=0`).

This aggregate includes:

- `lan_test.tscn`
- `gameplay_corrections_v98_test.tscn`
- `touch_controls_compact_test.tscn`
- `smoke_test.tscn`
- map coverage, school path and sudden-death tests
- progression, tutorial, Arabic UI, quality and shader tests

The smoke fixture was made deterministic by normalizing the player onto the solid core before jump/grab assertions and waiting for the authoritative attack counter; it then passed twice independently and in the release aggregate.

#### V9.8 gameplay-correction runtime

`gameplay_corrections_v98_test.tscn` finished with **0 failures**. It checks:

- room containment, low spawn origins and overhead blockers on both hide maps;
- real `Arena.get_spawn_point()` projection for seeker and hider groups on maps 5 and 6;
- room identities and landmarks;
- all five trampoline-only routes, pad spacing, real slide collision, summit destinations and non-buried mountain ledges;
- absence of trampoline parkour in normal mode;
- coherent shrink tiers and exact level-y collision surfaces.

#### Rendered animation validation

Executed sequentially under Xvfb/OpenGL3.  
Result: **0 failures**, **26 PNG frames**.

#### Real multiprocess network and persistence validation

Result: **`MULTIPROCESS_SUITE failures=0`** across:

- normal ENet host/client flow;
- colour/detail synchronization;
- race respawn synchronization;
- three-process capacity/registration;
- fresh-process profile write/read persistence.

The intentional corrupt-profile parse message in progression-v2 remains negative test coverage.

### 3. Real visual evidence

`tools/capture_v98_corrections.tscn` captured 1280×720 images from the real built geometry under Godot 4.7/Xvfb:

- `validation_evidence_v980/trampoline_mountain_route.png`
- `validation_evidence_v980/hide_room_identities.png`
- `validation_evidence_v980/unified_level_arena.png`

All 23 active map-selection thumbnails were also regenerated at 480×270 from real geometry after the final floor/room changes.

### 4. Remaining hardware/export boundary

No Android handset or Android SDK/build-tools were available in this workspace. Therefore:

- the source and Godot runtime paths are validated;
- package metadata, ARMv7/ARM64 settings and version code are statically validated;
- no APK/AAB claim is made;
- final thumb comfort, haptic behavior and display-cutout/notch behavior still require a two-device Android pass.

### 5. Release conclusion

All requested gameplay corrections are implemented and covered by clean static, direct-runtime, rendered and multiprocess validation. Version **9.8.0** is approved as a **source release candidate** for manifest-backed packaging and delivery.

---
