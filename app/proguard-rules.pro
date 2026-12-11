# TagLib constructs its result types from JNI.
-keep class com.kyant.taglib.** { *; }

# The local SABR protocol reader calls these methods through Android WebView.
-keepclassmembers class app.semplice.player.plugins.PublicSabr$Pipe { @android.webkit.JavascriptInterface <methods>; }
