-keepclassmembers class dev.cinesync.web.JsBridge {
    public *;
}
-keepattributes JavascriptInterface
-keep class kotlinx.serialization.** { *; }
-dontwarn kotlinx.serialization.**
