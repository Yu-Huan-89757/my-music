# Keep WebView JS interfaces if you add @JavascriptInterface later.
-keepclassmembers class com.himusic.player.MainActivity$WebAppInterface {
    @android.webkit.JavascriptInterface <methods>;
}
