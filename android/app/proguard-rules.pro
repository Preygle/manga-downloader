# kotlinx.serialization: keep generated serializers of the API models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class com.preygle.mangabinder.** {
    *** Companion;
}
-keepclasseswithmembers class com.preygle.mangabinder.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.preygle.mangabinder.**$$serializer { *; }
