-keep class com.cronosmanager.app.engine.NativeBridge { *; }
-keep class com.cronosmanager.app.engine.NativeEventCallback { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

-keepclassmembers class rikka.shizuku.Shizuku { *; }

-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.cronosmanager.app.data.**$$serializer { *; }
-keep @kotlinx.serialization.Serializable class com.cronosmanager.app.data.** { *; }
-keepclassmembers class com.cronosmanager.app.data.** {
    *** Companion;
}
-keepclasseswithmembers class com.cronosmanager.app.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-dontwarn org.apache.commons.net.**
-keep class org.apache.commons.net.ftp.FTPFileEntryParser { *; }
-keep class org.apache.commons.net.ftp.parser.** { *; }

-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

-dontwarn com.android.apksig.**

-dontwarn org.lsposed.hiddenapibypass.**
-keep class org.lsposed.hiddenapibypass.** { *; }

# PDFBox Android + Bouncy Castle (pinned 1.87)
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn org.bouncycastle.**
-keep class com.tom_roush.pdfbox.pdmodel.encryption.** { *; }
-keep class org.bouncycastle.jce.provider.BouncyCastleProvider { *; }
