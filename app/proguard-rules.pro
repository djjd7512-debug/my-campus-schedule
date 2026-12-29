# Keep Room entities and DAOs
-keep class com.personal.campus.schedule.data.local.entity.** { *; }

# JExcelApi (.xls) optional classes not needed at runtime
-dontwarn jxl.**
-dontwarn java.awt.**
-dontwarn javax.swing.**
-keep class jxl.** { *; }
