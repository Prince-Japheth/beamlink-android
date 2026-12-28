-keepattributes *Annotation*
-keep class kotlinx.serialization.** { *; }
-keep class com.beamlink.protocol.model.** { *; }
-keep class org.webrtc.** { *; }
-dontwarn org.webrtc.**
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}
-keepclassmembers class org.webrtc.ScreenCapturerAndroid {
    android.media.projection.MediaProjection mediaProjection;
}

