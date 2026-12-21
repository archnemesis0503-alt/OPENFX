# OpenFx v1.0 native Java ProGuard / R8 rules (no WebView)
-keep class com.fxsound.nativeapp.dsp.** { *; }
-keep class com.fxsound.nativeapp.data.** { *; }
-dontwarn android.media.audiofx.**
-optimizationpasses 5
-allowaccessmodification
