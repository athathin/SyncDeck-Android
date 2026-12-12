# kotlinx.serialization: keep the generated serializers of the app's own classes
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class com.athathin.syncdeck.** {
    *** Companion;
}
-keepclasseswithmembers class com.athathin.syncdeck.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
