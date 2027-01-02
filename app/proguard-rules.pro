# Called from native code via JNI.
-keep class app.flashbrowser.FlashNative { *; }
-keep class app.flashbrowser.JsValue { *; }
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
