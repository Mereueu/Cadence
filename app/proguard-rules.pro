# Media3 and Compose ship their own consumer rules.
# Keep the playback service, which the system starts by name.
-keep class com.cadence.player.playback.PlaybackService { *; }
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn sun.misc.**
-dontwarn java.lang.reflect.AnnotatedType
-ignorewarnings

# The code is public, so keep names and line numbers: crash details stay readable.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# Recording a mix asks Media3's audio output how far it has got (OutputTap).
-keepclassmembers class androidx.media3.exoplayer.audio.DefaultAudioSink { android.media.AudioTrack audioTrack; }

# Reads and writes song tags; finds its tag types by name.
-keep class org.jaudiotagger.** { *; }
-dontwarn org.jaudiotagger.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.swing.**
