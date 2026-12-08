# Keep kotlinx.serialization models and serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.hostscreenshare.network.**$$serializer { *; }
-keep,includedescriptorclasses class com.hostscreenshare.domain.model.**$$serializer { *; }

# Keep WebRTC native JNI classes
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
