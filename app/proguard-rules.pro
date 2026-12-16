# WAYNCYPER R8 / ProGuard rules
-keepclassmembers class * extends android.content.BroadcastReceiver { *; }
-keepclassmembers class * extends android.app.Service { *; }
-keep class com.wayncyper.chat.NativeLlm { *; }
-keep interface com.wayncyper.chat.TokenCallback { *; }
-keepclassmembers class * implements com.wayncyper.chat.TokenCallback { *; }
-keepclasseswithmembers class * {
    native <methods>;
}
-keepattributes *Annotation*
-dontwarn androidx.camera.**
