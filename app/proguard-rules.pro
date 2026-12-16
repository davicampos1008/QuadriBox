# Keep Moshi / Retrofit DTOs and Room entities intact for release builds
-keep class com.example.data.remote.** { *; }
-keep class com.example.data.local.** { *; }
-keep class com.github.junrar.** { *; }
-dontwarn com.github.junrar.**
-dontwarn org.slf4j.**
