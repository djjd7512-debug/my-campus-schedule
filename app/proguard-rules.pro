# Keep Room entities and DAOs
-keep class com.personal.campus.schedule.data.local.entity.** { *; }

# Keep WebView JavascriptInterface methods for same-origin JWXT sync bridge
-keepclassmembers class com.personal.campus.schedule.ui.importer.** {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes *Annotation*

# JExcelApi (.xls) optional classes not needed at runtime
-dontwarn jxl.**
-dontwarn java.awt.**
-dontwarn javax.swing.**
-keep class jxl.** { *; }
