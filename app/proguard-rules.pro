# Làm rối mã: giữ thư viện bản đồ nguyên vẹn, phần còn lại của app bị đổi tên/khó đọc
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**
-keepattributes *Annotation*
