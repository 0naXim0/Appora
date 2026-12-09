# Appora ProGuard rules

# Keep the application's own code intact: the app is small and correctness
# after shrinking is worth more than a few hundred KB. This protects Compose
# call sites, ViewModels, receivers and engine bridge classes from
# aggressive R8 rewrites that only manifest on release builds.
-keep class com.appora.app.** { *; }

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.appora.app.**$$serializer { *; }
-keepclassmembers class com.appora.app.** { *** Companion; }
-keepclasseswithmembers class com.appora.app.** { kotlinx.serialization.KSerializer serializer(...); }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Timber
-dontwarn org.jetbrains.annotations.**

# Keep Room entities metadata
-keep class com.appora.app.data.db.** { *; }

# WorkManager workers are instantiated reflectively
-keep class * extends androidx.work.CoroutineWorker { <init>(...); }
-keep class * extends androidx.work.Worker { <init>(...); }

# Native engine bridge
-keep class com.appora.app.data.engine.** { *; }
