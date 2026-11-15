# Keep Media3/Transformer internals referenced reflectively by their players and muxers.
-dontwarn androidx.media3.**
-keep class androidx.media3.** { *; }
-keep interface androidx.media3.** { *; }

# CameraX uses reflection for extension vendors.
-keep class androidx.camera.** { *; }
-dontwarn androidx.camera.**

# Hilt/Dagger generated code.
-keep,allowobfuscation @interface dagger.hilt.android.qualifiers.**
-keepclasseswithmembernames class * { @javax.inject.Inject <init>(...); }
-keepclasseswithmembernames class * { @javax.inject.Inject <fields>; }
-keepclasseswithmembernames class * { @javax.inject.Inject <methods>; }

# Room generated implementations are looked up by name.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }

# Compose runtime retains its own rules.
-dontwarn org.jetbrains.annotations.**

# Kotlin serialization for type-safe navigation routes.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.** { *; }
