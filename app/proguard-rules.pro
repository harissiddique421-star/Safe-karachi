# Firestore model classes are mapped manually (no reflection), so no keep rules
# are needed for them. Keep kotlinx.serialization route classes.
-keepattributes *Annotation*, InnerClasses
-keep,includedescriptorclasses class pk.safekarachi.app.**$$serializer { *; }
-keepclassmembers class pk.safekarachi.app.** { *** Companion; }
-keepclasseswithmembers class pk.safekarachi.app.** { kotlinx.serialization.KSerializer serializer(...); }
