-keep class com.solson.inference.nativeengine.NativeLlamaBridge { *; }
-keep class com.solson.inference.nativeengine.NativeLlamaBridge$* { *; }
-keepclassmembers class * implements com.solson.inference.nativeengine.NativeLlamaBridge$GenerationCallback {
    public void onPhase(int);
    public void onTokenCount(int);
}
-keep class com.solson.inference.nativeengine.NativeStableDiffusionBridge { *; }
-keep class com.solson.inference.nativeengine.NativeStableDiffusionBridge$* { *; }
-keepclassmembers class * implements com.solson.inference.nativeengine.NativeStableDiffusionBridge$ProgressCallback {
    public void onStepProgress(int, int);
}
-keep class com.solson.inference.nativeengine.NativeVisionBridge { *; }
-keepattributes Signature,*Annotation*
