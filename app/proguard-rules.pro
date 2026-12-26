# Add project specific ProGuard rules here.
# Keep JavaScript interface methods used by WebView
-keepclassmembers class com.mustafaajami.maknun.MainActivity$AudioBridge {
    @android.webkit.JavascriptInterface <methods>;
}
