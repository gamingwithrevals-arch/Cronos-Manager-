# The Rust side calls this class and method by name.
-keep class com.cronoszip.app.engine.NativeBridge { *; }
-keep class com.cronoszip.app.engine.NativeEventCallback { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep Kotlinx Serialization models & generated serializers for JNI JSON bridge.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.cronoszip.app.data.**$$serializer { *; }
-keepclassmembers class com.cronoszip.app.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.cronoszip.app.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class com.cronoszip.app.data.** { *; }

# Apache Commons Net (FTP/LAN)
-dontwarn org.apache.commons.net.**
-keep class org.apache.commons.net.** { *; }
