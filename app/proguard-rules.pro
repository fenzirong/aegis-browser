# =============================================================================
# Aegis Browser — R8 / ProGuard rules
# =============================================================================

# Keep line numbers for readable crash reports, hide the original source file name.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*,RuntimeVisibleAnnotations,RuntimeInvisibleAnnotations,Exceptions

# -----------------------------------------------------------------------------
# WebView JavaScript bridge — every @JavascriptInterface method is called by name
# -----------------------------------------------------------------------------
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class * implements android.webkit.JavascriptInterface { *; }
-keepattributes JavascriptInterface
-keepclassmembers class * extends android.webkit.WebViewClient { public *; }
-keepclassmembers class * extends android.webkit.WebChromeClient { public *; }

# -----------------------------------------------------------------------------
# Room
# -----------------------------------------------------------------------------
-keep class * extends androidx.room.RoomDatabase { public protected *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-dontwarn androidx.room.paging.**

# -----------------------------------------------------------------------------
# Kotlinx Serialization
# -----------------------------------------------------------------------------
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    *** serializer(...);
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclasseswithmembers class ** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.aegis.browser.**$$serializer { *; }
-keepclassmembers class com.aegis.browser.** {
    *** Companion;
}
-keepclasseswithmembers class com.aegis.browser.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# -----------------------------------------------------------------------------
# OkHttp / Okio
# -----------------------------------------------------------------------------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepnames class okhttp3.internal.publicsuffix.PublicSuffixDatabase
-keepclassmembers class okhttp3.internal.platform.** { *; }

# -----------------------------------------------------------------------------
# Kotlin metadata / coroutines
# -----------------------------------------------------------------------------
-keep class kotlin.Metadata { *; }
-keepclassmembers class kotlin.Metadata { public <methods>; }
-dontwarn kotlinx.coroutines.**
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}

# -----------------------------------------------------------------------------
# ZXing (QR / barcode core)
# -----------------------------------------------------------------------------
-keep class com.google.zxing.** { *; }
-dontwarn com.google.zxing.**

# -----------------------------------------------------------------------------
# AndroidX Security / DataStore
# -----------------------------------------------------------------------------
-keep class androidx.security.crypto.** { *; }
-dontwarn androidx.security.crypto.**
-keep class androidx.datastore.** { *; }

# -----------------------------------------------------------------------------
# Tink (transitive dependency of androidx.security:security-crypto)
#
# Tink annotates its public surface with Error Prone annotations that are
# compile-only and therefore absent from the runtime classpath. R8 treats the
# dangling references as fatal unless they are explicitly tolerated.
# -----------------------------------------------------------------------------
-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.api.client.http.**
-dontwarn javax.annotation.concurrent.**
-keep class com.google.crypto.tink.** { *; }

# -----------------------------------------------------------------------------
# Compose
# -----------------------------------------------------------------------------
-dontwarn androidx.compose.**
-keep class androidx.compose.runtime.** { *; }

# -----------------------------------------------------------------------------
# General noise
# -----------------------------------------------------------------------------
-dontwarn javax.annotation.**
-dontwarn org.jetbrains.annotations.**
-keep class org.json.** { *; }
