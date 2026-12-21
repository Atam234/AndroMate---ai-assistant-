-keepclassmembers class com.tuc6.core.lesson.** { *; }
-keep,includedescriptorclasses class com.tuc6.core.**$$serializer { *; }
-dontwarn org.slf4j.**
# ShizukuShell calls Shizuku.newProcess by reflection
-keepclassmembers class rikka.shizuku.Shizuku { private static *** newProcess(...); }
-keep class rikka.shizuku.ShizukuRemoteProcess { *; }
# Porcupine loads its JNI bindings by name
-keep class ai.picovoice.** { *; }
# sherpa-onnx (on-device wake word) reads its config fields by name from JNI
-keep class com.k2fsa.sherpa.onnx.** { *; }
