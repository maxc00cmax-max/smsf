# R8 Maximum Obfuscation, Anti-Decompile & Anti-Trace Hardening
-repackageclasses 'o.a'
-allowaccessmodification
-overloadaggressively
-renamesourcefileattribute P
-optimizationpasses 5

# Strip all debug logs and Kotlin Intrinsics parameter-name leaks
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
}
-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
    public static void checkNotNull(...);
    public static void checkNotNullParameter(...);
    public static void checkNotNullExpressionValue(...);
    public static void checkExpressionValueIsNotNull(...);
    public static void checkParameterIsNotNull(...);
}

# Preserve Android Entry Points declared in AndroidManifest.xml
-keep public class com.example.HisnApplication
-keep public class com.example.MainActivity
-keep public class com.example.sms.SmsBroadcastReceiver
-keep public class com.example.sms.SmsStatusReceiver
-keep public class com.example.sms.BootAndTimeReceiver
-keep public class com.example.sms.SmsForwardService
-keep public class com.example.sms.SmsWatchdogJobService
-keep public class com.example.sms.NotificationRelayService
-keep public class com.example.sms.KeepAliveAlarmReceiver
-keep public class com.example.sms.ScreenWakeActivity

# Room Entities and Generated Implementations
-keep class * extends androidx.room.RoomDatabase
-keepclassmembers class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class *
-dontwarn androidx.room.paging.**

# OkHttp / Annotation Keep
-keep @androidx.annotation.Keep class * { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
