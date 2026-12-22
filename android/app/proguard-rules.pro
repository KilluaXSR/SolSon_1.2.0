# Keep core data contracts, inference API, and UI-free experience DTOs
-keep class com.solson.core.model.** { *; }
-keep class com.solson.inference.api.** { *; }
-keep class com.solson.core.experience.api.** { *; }

# Keep WorkManager worker constructors invoked reflectively
-keep class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# Keep Room database implementations and entities
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }

# Keep kotlinx.serialization generated serializers and Companion hooks
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.solson.**$$serializer { *; }
-keepclassmembers class com.solson.** {
    *** Companion;
}
-keepclasseswithmembers class com.solson.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep Tesseract4Android offline OCR JNI classes
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }

