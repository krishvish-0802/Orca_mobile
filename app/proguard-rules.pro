# Module-specific rules live in each library's consumer-rules.pro.

# Discover's WebView calls these by name from the page's JavaScript.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
