# Keep any method exposed to WebView JS
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface
-keepattributes *Annotation*
-keepattributes InnerClasses

# kotlinx.serialization
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class dev.cinesync.**$$serializer { *; }
-keepclassmembers class dev.cinesync.** { *** Companion; }
-keepclasseswithmembers class dev.cinesync.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.liton.cinesync.**$$serializer { *; }
-keepclassmembers class com.liton.cinesync.** { *** Companion; }
-keepclasseswithmembers class com.liton.cinesync.** { kotlinx.serialization.KSerializer serializer(...); }
