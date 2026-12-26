-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class ir.example.diabetesnative.** {
    *** Companion;
}
-keepclasseswithmembers class ir.example.diabetesnative.domain.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep class androidx.room.** { *; }
