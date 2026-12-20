# MediaPipe usa reflexión/JNI.
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**
# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-keepclassmembers class **$$serializer { *; }
-keep,includedescriptorclasses class mx.com.iscit.lisamx.**$$serializer { *; }
