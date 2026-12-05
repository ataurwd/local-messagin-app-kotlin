# Keep Kotlinx Serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.offlineconnect.**$$serializer { *; }
-keepclassmembers class com.offlineconnect.** {
    *** Companion;
}
-keepclasseswithmembers class com.offlineconnect.** {
    kotlinx.serialization.KSerializer serializer(...);
}
