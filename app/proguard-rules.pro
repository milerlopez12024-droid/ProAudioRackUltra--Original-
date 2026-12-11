# Interfaz AIDL y UserService de Shizuku: se instancian por reflexión en otro proceso
-keep class com.proaudiorack.dsp.IRackAudioService { *; }
-keep class com.proaudiorack.dsp.IRackAudioService$Stub { *; }
-keep class com.proaudiorack.dsp.IRackAudioService$Stub$Proxy { *; }
-keep class com.proaudiorack.dsp.capture.AudioCaptureUserService { *; }
-keepclassmembers class com.proaudiorack.dsp.capture.AudioCaptureUserService {
    public <init>(...);
}
-keep class com.proaudiorack.dsp.** { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
