# AdotModuBridge ProGuard rules (release minify is disabled by default)

# JS 브리지(window.DroidPodBridge) 메서드는 난독화/제거 대상에서 제외한다.
-keepclassmembers class com.eal.adotmodubridge.MainActivity$Bridge {
    @android.webkit.JavascriptInterface <methods>;
}
