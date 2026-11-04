# Keep kotlinx.serialization metadata for the Supabase row models.
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class com.ravers.app.**$$serializer { *; }
-keepclassmembers class com.ravers.app.** { *** Companion; }
