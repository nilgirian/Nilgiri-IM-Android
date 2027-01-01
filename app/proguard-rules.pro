# Nilgiri IM release rules (Android #20). Libraries ship their own consumer
# rules (kotlinx-serialization, OkHttp, Compose, Firebase, DataStore); these
# add what the app relies on so release behaves like debug.

# Readable crash traces after retrace, and generic signatures.
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature
-renamesourcefileattribute SourceFile

# kotlinx.serialization: @Serializable classes keep their generated
# serializer and companion so serializer() lookups still resolve.
-keep,includedescriptorclasses class net.nilgiri.imclient.**$$serializer { *; }
-keepclassmembers class net.nilgiri.imclient.** {
    *** Companion;
}
-keepclasseswithmembers class net.nilgiri.imclient.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers @kotlinx.serialization.Serializable class net.nilgiri.imclient.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp / Okio / SSE: optional platform providers are not on Android.
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# BuildConfig.VERSION_NAME / VERSION_CODE are read for the splash and login.
-keep class net.nilgiri.imclient.BuildConfig { *; }
