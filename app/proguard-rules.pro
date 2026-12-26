# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.

# Pack obfuscated classes into a single package to shrink DEX string pools
-repackageclasses

# ── Retrofit ──
-keepattributes Signature, InnerClasses, EnclosingMethod
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations
-keep,allowobfuscation,allowshrinking class kotlin.coroutines.Continuation
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-if interface * { @retrofit2.http.* <methods>; }
-keep,allowobfuscation interface <1>
-keep,allowobfuscation,allowshrinking class retrofit2.Response
-keep,allowobfuscation,allowshrinking interface retrofit2.Call
-keep class com.aynuaio.www.api.** { *; }
-dontwarn org.codehaus.mojo.animal_sniffer.IgnoreJRERequirement
-dontwarn javax.annotation.**
-dontwarn kotlin.Unit
-dontwarn retrofit2.KotlinExtensions
-dontwarn retrofit2.KotlinExtensions$*

# ── Gson (targeted model & TypeToken rules only) ──
-keepattributes Signature, Exceptions, *Annotation*
-dontwarn sun.misc.**
-keep class com.aynuaio.www.model.** { *; }
-keep class com.aynuaio.www.api.UserProjectItem { *; }
-keep class com.aynuaio.www.data.PowerSnapshot { *; }
-keep class com.aynuaio.www.data.PowerReading { *; }
-keep class com.aynuaio.www.data.PowerDay { *; }
-keep class com.aynuaio.www.data.UseCodeQuota { *; }
-keep class com.aynuaio.www.data.ProjectAccountsSnapshot { *; }
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken
-keepclasseswithmembers class * { @com.google.gson.annotations.SerializedName <fields>; }

# ── Kotlin Metadata (required for suspend function return types) ──
-keep class kotlin.Metadata { *; }
-keepclassmembers class **$WhenMappings {
    <fields>;
}

# ── OkHttp / Okio ──
-dontwarn okhttp3.**
-dontwarn okio.**

# ── Compose (relies on official consumer rules; do NOT keep entire package) ──
-dontwarn androidx.compose.**

# ── Jetpack Security (relies on official consumer rules) ──
-dontwarn androidx.security.**
-dontwarn com.google.errorprone.annotations.**

# ── ZXing Embedded (QR Scanner: keep camera preview & decoder view) ──
-keep class com.journeyapps.barcodescanner.CameraPreview { *; }
-keep class com.journeyapps.barcodescanner.BarcodeView { *; }
-keep class com.journeyapps.barcodescanner.camera.** { *; }
-dontwarn com.google.zxing.**

# ── Alipay App SDK ──
-keep class com.alipay.android.app.IAlixPay { *; }
-keep class com.alipay.android.app.IAlixPay$Stub { *; }
-keep class com.alipay.android.app.IRemoteServiceCallback { *; }
-keep class com.alipay.android.app.IRemoteServiceCallback$Stub { *; }
-keep class com.alipay.sdk.app.PayTask { public *; }
-keep class com.alipay.sdk.app.AuthTask { public *; }
-keep class com.alipay.sdk.app.H5PayCallback { <fields>; <methods>; }
-keep class com.alipay.android.phone.mrpc.core.** { *; }
-keep class com.alipay.apmobilesecuritysdk.** { *; }
-keep class com.alipay.mobile.framework.service.annotation.** { *; }
-keep class com.alipay.mobilesecuritysdk.face.** { *; }
-keep class com.alipay.tscenter.biz.rpc.** { *; }
-keep class com.ta.utdid2.** { *; }
-keep class com.ut.device.** { *; }
-dontwarn com.alipay.**
-dontwarn com.ta.utdid2.**
-dontwarn com.ut.device.**
