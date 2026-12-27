# ==============================================================================
# NoteLab v1.0.0 — R8 / ProGuard Release Hardening Rules
# ==============================================================================

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable

# --- Room Database & Entities ---
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class com.bodybth.notelab.core.storage.** { *; }

# --- DataStore & Backup Manifest Codec ---
-keep class com.bodybth.notelab.core.storage.backup.** { *; }
-keep class com.bodybth.notelab.core.model.** { *; }

# --- AndroidX Biometric ---
-keep class androidx.biometric.** { *; }
-dontwarn androidx.biometric.**

# --- PDFBox-Android (Lazy Vector Export & On-Demand PDF Search/Selection) ---
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-keep class com.tom_roush.harmony.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn com.tom_roush.harmony.**
-dontwarn org.bouncycastle.**
-dontwarn org.apache.commons.logging.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.xml.**
-dontwarn org.w3c.dom.**

# --- Kotlin Coroutines ---
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**
