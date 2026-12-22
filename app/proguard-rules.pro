# Preserve ML Kit unbundled OCR entry points
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.vision.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# Keep parcelables and coroutines metadata
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
