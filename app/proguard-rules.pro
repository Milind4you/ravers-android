# Keep kotlinx.serialization metadata for the Supabase row models.
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.ravers.app.**$$serializer { *; }
-keepclassmembers class com.ravers.app.** { *** Companion; }

# Every serializable app model (row models, local prefs, wallet payloads).
-keepclassmembers @kotlinx.serialization.Serializable class com.ravers.app.** {
    *** Companion;
    *** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.ravers.app.** { *; }

# Supabase-kt and Ktor resolve plugins and engines at runtime; keep them whole.
-keep class io.github.jan.supabase.** { *; }
-keep class io.ktor.** { *; }
-dontwarn org.slf4j.**
-dontwarn java.lang.management.**
-dontwarn io.ktor.**
-dontwarn kotlinx.serialization.**
