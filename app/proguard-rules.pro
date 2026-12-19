# Keep kotlinx.serialization models & Nav3 @Serializable keys under R8 minification
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.example.kernelman.**$$serializer { *; }
-keepclassmembers class com.example.kernelman.** {
    *** Companion;
}
-keepclasseswithmembers class com.example.kernelman.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.example.kernelman.** { *; }

# Keep WorkManager CoroutineWorkers instantiated via reflection
-keep class com.example.kernelman.boot.*Worker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
