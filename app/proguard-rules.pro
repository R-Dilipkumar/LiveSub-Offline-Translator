# Libraries that native code or reflection reaches into by name. LiveSub's own classes need no rules.

-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**

# Vosk calls its library through JNA
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { public *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
-dontwarn com.sun.jna.**

-keep class com.google.mlkit.nl.translate.** { *; }
-dontwarn com.google.mlkit.nl.translate.**
# ML Kit creates its registrars by reflection; without their constructors nothing translates
-keep class * implements com.google.firebase.components.ComponentRegistrar { public <init>(); }

# Firefox's translation engine finds its calls by this name
-keep class io.github.yinvoker.foxlet.NativeBridge { *; }
