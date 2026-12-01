# ═══════════════════════════════════════════════════════════════
# SENTINEL X V12.0 — ProGuard Rules
# ═══════════════════════════════════════════════════════════════

# Keep Kotlin metadata
-keepattributes *Annotation*
-keepattributes Signature
-keepattributes InnerClasses
-keepattributes EnclosingMethod

# Keep data classes
-keep class com.example.mt5aiagent.** { *; }

# ═══ TENSORFLOW LITE ═══
-keep class org.tensorflow.lite.** { *; }
-keep class org.tensorflow.lite.gpu.** { *; }
-dontwarn org.tensorflow.lite.**

# ═══ ML KIT ═══
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**

# ═══ OKHTTP ═══
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }

# ═══ JSON ═══
-keep class org.json.** { *; }

# ═══ ROOM ═══
-keep class androidx.room.** { *; }
-keep @androidx.room.Entity class * { *; }

# ═══ COROUTINES ═══
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# ═══ ENUM ═══
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# ═══ PARCELABLE ═══
-keep class * implements android.os.Parcelable {
    public static final android.os.Parcelable$Creator *;
}

# ═══ SERIALIZABLE ═══
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}
