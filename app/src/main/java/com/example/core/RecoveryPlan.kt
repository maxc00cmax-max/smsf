package com.example.core

/**
 * What the app does after a failure, written out so she can read it on the phone.
 *
 * Every step here is implemented; this object is the single place that names them, and the emergency
 * screen renders it. A step that is not implemented does not belong in this list.
 */
object RecoveryPlan {

    data class Step(val title: String, val detail: String)

    val steps: List<Step> = listOf(
        Step(
            "١. الرسالة بتتحفظ قبل الإرسال",
            "كل رسالة تتسجل في قاعدة البيانات على الهاتف قبل أي محاولة إرسال، فلو التطبيق قفل أو الهاتف اتقفل، الرسالة تفضل موجودة."
        ),
        Step(
            "٢. المحاولة اللي اتقطعت بترجع للطابور",
            "أي رسالة فضلت «جاري الإرسال» من غير نتيجة بتترجع للطابور أول ما الخدمة ترجع تشتغل، وتتحاول تاني."
        ),
        Step(
            "٣. الخطأ بيتسجل ويتقال",
            "أي خطأ في أي جزء بيتسجل بسبب واضح، وبيوصل إشعار على الهاتف فيه اسم الجزء اللي وقف."
        ),
        Step(
            "٤. لو نفس الجزء وقع ٣ مرات في ١٠ دقايق",
            "الجزء ده بس بيتوقف مؤقتاً، وباقي التطبيق يكمل شغل. بيوصلك إشعار باسم الجزء وسببه."
        ),
        Step(
            "٥. الرجوع التلقائي",
            "الجزء المتوقف بيرجع لوحده بعد ٣٠ دقيقة، وبيوصلك إشعار إنه رجع. وينفع ترجّعه فوراً من شاشة الطوارئ."
        ),
        Step(
            "٦. لو التطبيق نفسه وقع",
            "بيتسجل وقت الوقوع وسببه، وبيتبعت إشعار، والخدمة بتحاول ترجع تلقائياً خلال ثواني."
        ),
        Step(
            "٧. مفيش شبكة؟ مفيش تعليق",
            "كل اتصال بالشبكة له مهلة محددة. لو الشبكة بطيئة أو مقطوعة، الرسالة تترجع للطابور بدل ما الشاشة تعلّق."
        )
    )

    fun summaryArabic(): String = steps.joinToString("\n\n") { "${it.title}\n${it.detail}" }
}
