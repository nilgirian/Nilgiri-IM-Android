# Nilgiri IM — keep kotlinx.serialization and OkHttp when minify is turned on.
-keepattributes *Annotation*, InnerClasses, Signature
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-keepclassmembers class **.$$serializer {
    <fields>;
    <methods>;
}
