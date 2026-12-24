برومت تطوير «حصن الرسائل» (SMSF) — نسخة أوفلاين

انت مهندس أندرويد كبير، والشغل على مشروع Kotlin موجود بالفعل. نفّذ المطلوب تحت حرفيًا، ومتغيّرش الشكل ولا التصميم ولا أي نص ظاهر للمستخدم.

٠) خريطة الكود اللي هتشتغل عليه (اقرأها الأول)
- الحزمة com.aistudio.hisnsms.v8k4m2، Kotlin + Jetpack Compose + Room 2.7 (KSP)، AGP 9.1.1، Gradle 9.3.1، minSdk 24. التطبيق أوفلاين بالكامل، من غير سيرفر، ومفيش أي API خارجي غير Telegram لو المستخدمة فعّلته.
- app/src/main/java/com/example/HisnApplication.kt: فيه database (AppDatabase)، vault (KeystoreVault : VaultStore)، securityRepository، telegramCredentials (TelegramCredentialStore)، cloudRepository.
- data/AppDatabase.kt: version = 9، entities: SmsDispatchEntity (sms_dispatches)، MissedInboundEntity (missed_inbound)، SmsPartReceipt (sms_part_receipts)، MoneyMovementEntity (money_movements)، MoneyBaselineEntity (money_baselines)، ومعاها Migrations مرقّمة.
- sms/SmsBroadcastReceiver.kt: بيستقبل SMS_RECEIVED، بيستخدم goAsync + SmsMultipartAssembler، وبيسجّل الفقدان في MissedInboundEntity بـMissedReason.
- sms/InboundQueueWriter.kt: بيكتب صف لكل وجهة في sms_dispatches بـdedupeHash (من providerIdentity) وstatus = PENDING، وبيسجل المال في money_movements قبل الفلترة.
- sms/SectionMatcher.kt: مطابقة المرسل/النص بثلاث أوضاع SENDER_ONLY وSENDER_OR_BODY وALL_SMS، مع normalizeText/normalizeCompact.
- sms/SmsForwardService.kt: FGS من نوع specialUse، وفيه LOOP_INTERVAL_MS = 45_000، PRUNE_INTERVAL_MS = ساعة، INBOX_CATCH_UP_INTERVAL_MS = 5 دقايق، MONEY_BOT_SYNC_MS = 30 ثانية.
- sms/SmsWatchdogJobService.kt: JobService بيتجدول كل 15 دقيقة.
- sms/NotificationRelayService.kt: NotificationListenerService، بيقرأ EXTRA_TITLE/BIG_TEXT/TEXT/SUB_TEXT/TEXT_LINES، سقف 1200 حرف، MIRROR_ATTEMPTS = 4، MIRROR_RECHECK_MS = 800.
- sms/BootAndTimeReceiver.kt (BOOT_COMPLETED، MY_PACKAGE_REPLACED، TIME_SET، TIMEZONE_CHANGED)، sms/SmsStatusReceiver.kt (SENT/DELIVERED)، sms/ScreenWakeActivity.kt.
- data/RetentionPolicy.kt: احتفاظ 7 أيام افتراضي، من 1 لـ90، ونص REDACTED_BODY. data/QueueCapPolicy.kt: BACKLOG_CEILING = 50_000، DRAIN_BATCH = 20، DROP_REASON.
- ui/MainViewModel.kt (2418 سطر، MainUiState) + ui/user/UserDashboardScreen.kt + ui/user/UserSettingsTab.kt + ui/components/HisnSwitch.kt.

١) الأداء
١.١ الإقلاع البارد: قِس من process start لحد أول frame للداشبورد. الهدف p95 < 1200ms على جهاز mid-range، و< 800ms من تاني تشغيل. انقل كل شغل مش ضروري للشاشة الأولى (refreshSystemState، syncSupportAndLicenseWithServer اللي في onResume، وتحميل installedApps) على Dispatchers.IO مع تأجيل بعد أول frame، من غير ما تشيل أي وظيفة.
١.٢ الذاكرة: MainUiState فيه أكتر من 60 حقل، وMainViewModel 2418 سطر. فكّك الحالة لمجموعات (settings / licenses / channels / telegram) بـstate holders أو ViewModels فرعية، والهدف PSS < 220MB بعد 30 دقيقة استخدام.
١.٣ قاعدة البيانات: شغّل WAL، واعمل indices على sms_dispatches(status, createdAtMs) و(dedupeHash, destinationId, status)، وANALYZE بعد الـmigration. الهدف: زمن الاستعلام < 15ms عند 50 ألف صف.
١.٤ الكتابة المجمّعة: كل broadcast بيكتب صفوف لكل وجهة. اجمع الكتابات في @Transaction واحدة، وقلل flush للـvault (KeystoreVault.flushWrites) لمرة واحدة لكل حدث بدل مرة لكل صف.
١.٥ عدد الـwakeups: الـretry loop كل 45 ثانية شغال دايمًا. خلّيه event-driven: يشتغل لما يكون فيه PENDING أو IN_FLIGHT بس، ويقف بعد ما الطابور يفضى. الهدف < 24 wakeup في الساعة وقت السكون.

٢) تنوّع الالتقاط
٢.١ أضف SMS_DELIVER: receiver لـTelephony.Sms.Intents.SMS_DELIVER_ACTION مع permission BROADCAST_SMS وpriority عالي، جنب SMS_RECEIVED الحالي، ومنع الازدواج بـdedupeHash + providerIdentity. الهدف: صفر رسالة مكررة في 1000 رسالة اختبار.
٢.٢ multipart: SmsMultipartAssembler وsms_part_receipts موجودين. غطّي 2-10 أجزاء، وصول مقلوب، وجزء ناقص: بعد 3 ثواني من آخر جزء أرسل اللي وصل مع علامة [جزء ناقص]. الهدف: صفر تجميع خاطئ في 500 رسالة مجزأة.
٢.٣ الشرائح المتعددة: استخدم subId من الـintent + receiveSubscriptionId + ReceiveSimPolicy. الهدف: كل رسالة تتسجل بالـSIM اللي استقبلتها وتتبعت بالـSIM اللي المستخدمة اختارتها، من غير fallback صامت.
٢.٤ NotificationListenerService: غطّي MessagingStyle (واتساب/تيليجرام) بالرسائل المتعددة، وgroup summary، والإشعارات الصامتة والمختصرة والـongoing، وسقف 1200 حرف الحالي. الهدف: صفر crash في 2000 إشعار من 20 تطبيق.
٢.٥ إعادة التشغيل: اتأكد إن BootAndTimeReceiver + SmsWatchdogJobService بيرجعوا الـFGS والـlistener بعد BOOT_COMPLETED وMY_PACKAGE_REPLACED وTIME_SET. الهدف: < 10 ثواني من الإقلاع.
٢.٦ Doze وتقييد البطارية: REQUEST_IGNORE_BATTERY_OPTIMIZATIONS + دليل الشركة المصنعة + FGS specialUse، وزوّد inbox catch-up يقرأ SMS provider كل 5 دقايق لالتقاط أي رسالة الـbroadcast ضاع. الهدف: صفر رسالة مفقودة في اختبار 24 ساعة في Doze.
٢.٧ لو احتجت جدولة إضافية، استخدم WorkManager للحاجات اللي مش محتاجة دقة ثانية، ومتحولش الـFGS نفسه لـWorkManager.
٢.٨ سياسة الالتقاط: NotificationCapturePolicy وrefreshNotificationCapturePolicy بيحفظوا snapshot اللي الـlistener بيقرأه. أي تغيير في القواعد (التطبيقات المسموحة، CONTAINS_KEYWORD، REGEX_PATTERN، captureOngoing) لازم يظهر تأثيره على الـlistener من غير إعادة تشغيل التطبيق، والهدف < 2 ثانية من الحفظ.

٣) الدقة
٣.١ استخراج المبالغ: أرقام عربية-هندية (٠١٢٣)، فواصل آلاف، عملات (ج.م/EGP/SAR/USD)، وكلمات (خصم، شراء، مدين، سحب، تحويل). الهدف: دقة ≥ 98% على 300 رسالة حقيقية.
٣.٢ الأكواد: أي نمط OTP (4-8 أرقام مع كلمة code/رمز/كود) يتعامل معاملة خاصة: مايتخزنش نصًا في sms_dispatches، ويتحول لـ[كود محجوب] قبل التخزين. الهدف: صفر كود دخول مقروء في قاعدة البيانات.
٣.٣ إزالة التكرار: dedupeHash موجود. زوّد نافذة 5 دقايق لكل (hash, destinationId)، وde-dup على مستوى النص المُطبّع بـSectionMatcher.normalizeCompact.
٣.٤ الترتيب والطوابع: خزّن providerTimestampMs وreceivedAtMs منفصلين، وأرسل بترتيب providerTimestampMs مع كسر التعادل بـreceivedAtMs.
٣.٥ اتساق سجل المال: InboundQueueWriter بيكتب money_movements قبل الفلترة، وMoneyBaselineEntity بتحفظ خط الأساس. أي تعديل في الـparsing لازم يفضل متسق مع الاتنين: مجموع الحركات اليوم لازم يساوي مجموع المبالغ المستخرجة من نفس الرسائل بالظبط (± 0)، وخط الأساس مايتغيرش بأثر رجعي.

٤) السرعة
٤.١ الهدف: من onReceive لحد رد ناجح من الوجهة p95 < 1000ms (SMS: PendingIntent sent؛ Telegram: HTTP 200 وok=true).
٤.٢ OkHttp مع connection pooling وkeep-alive، وtimeouts مضبوطة (connect 5s، read 10s).
٤.٣ لو فيه أكتر من وجهة، ابعتهم بالتوازي بسقف 4 في نفس الوقت.

٥) الأمان
٥.١ شفّر قاعدة البيانات: SQLCipher أو تشفير على مستوى الحقول بـAES-GCM من Android Keystore، مع Migration آمنة v9 → v10 تحوّل البيانات الموجودة.
٥.٢ كل الأسرار (بوت تيليجرام، PIN، أي token) تفضل في KeystoreVault بس، وممنوع تتخزن في SharedPreferences عادية أو في Room.
٥.٣ OTP: حجب قبل التخزين (شوف ٣.٢)، ومسح آمن للمصفوفات اللي فيها أكواد.
٥.٤ allowBackup=false موجود؛ اتأكد إن dataExtractionRules وbackup_rules بيمنعوا تصدير قاعدة البيانات.
٥.٥ قلّل الصلاحيات: QUERY_ALL_PACKAGES تتشال وتتحول لـ<queries> intent filter بقدر الإمكان.
٥.٦ ممنوع تسجيل نص أي رسالة في Logcat أو في تقارير crash.

٦) منع الفقدان
٦.١ write-ahead: صف PENDING يتكتب في Room قبل أي محاولة إرسال، والـstatus يتحدث بعده بس.
٦.٢ الطابور دائم: SmsForwardService يقرأ من sms_dispatches، DRAIN_BATCH = 20، BACKLOG_CEILING = 50,000 مع DROP_REASON الحالي.
٦.٣ إعادة المحاولة: backoff تصاعدي (5s, 15s, 60s, 5m, 15m) × 6 محاولات، بعدها FAILED + إشعار واضح، ومن غير إعادة إرسال رسالة اتأكد تسليمها.
٦.٤ Idempotency: (dedupeHash, destinationId) هو المفتاح؛ إرسال مكرر لنفس المفتاح ممنوع.
٦.٥ تأكيد التسليم: SmsStatusReceiver يحدّث SENT/DELIVERED، وتيليجرام ok=true. الهدف: كل صف في sms_dispatches له حالة نهائية معروفة.
٦.٦ استرجاع بعد الانهيار: أي صف IN_FLIGHT عند الإقلاع يرجع PENDING مرة واحدة مع عدّاد. الهدف: صفر صف عالق بعد kill -9 في اختبار.
٦.٧ watchdog: SmsWatchdogJobService كل 15 دقيقة يتأكد إن الـFGS شغال ويشغله لو مش شغال.
٦.٨ اختبارات فشل إلزامية: kill العملية في نص الإرسال، شبكة مقطوعة، طيران، إعادة تشغيل الجهاز. كلها لازم تنتهي بصفر فقدان.

٧) قيود إلزامية
- ممنوع أي تغيير في الواجهة أو التصميم أو الألوان أو الخطوط أو التنقل أو النصوص الظاهرة.
- ممنوع حذف أي ميزة موجودة.
- أي تغيير في قاعدة البيانات لازم Migration مرقّمة (v9 → v10 → ...).
- أي تغيير لازم ييجي مع Unit Test (Robolectric مسموح) يغطي السلوك الجديد.
- بوابات الجودة الموجودة لازم تفضل خضراء: ktlint 1.5.0 وdetekt 1.23.8 (config/detekt/detekt.yml) عبر scripts/quality.sh، و./gradlew testDebugUnitTest jacocoTestReport مع سقف التغطية في scripts/check-coverage.mjs، و./gradlew assembleDebug.
- المشروع أوفلاين: ممنوع أي اعتماد على سيرفر أو API خارجي جديد.

٨) معايير القبول
[ ] الإقلاع البارد p95 < 1200ms
[ ] PSS < 220MB بعد 30 دقيقة استخدام
[ ] صفر رسالة مكررة في 1000 رسالة
[ ] صفر رسالة مفقودة في اختبار 24 ساعة Doze
[ ] صفر صف عالق بعد 10 حالات kill
[ ] p95 من onReceive للإرسال < 1000ms
[ ] دقة المبالغ ≥ 98% على 300 رسالة
[ ] صفر كود OTP نصًا في قاعدة البيانات
[ ] Migration v9 → v10 مختبرة على نسخة فيها 1000 صف
[ ] الـ511 اختبار الموجودين لسه ناجحين
[ ] مفيش تغيير بصري: مقارنة screenshots قبل/بعد متطابقة

٩) ممنوعات
- ممنوع تلمس ui/theme/* أو الألوان أو الـtypography.
- ممنوع تغيير أي نص ظاهر في strings.xml.
- ممنوع حذف MissedInboundEntity أو MissedReason أو أي reason منه.
- ممنوع تعطيل الحجب أو التشفير لأي سبب.
- ممنوع أي logging لنص الرسائل.
- ممنوع رفع أو خفض targetSdk أو minSdk في التغيير ده.
