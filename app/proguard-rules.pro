# Keep youtubedl-android and Jackson VideoInfo mapping models
-keep class com.yausername.youtubedl_android.mapper.** { *; }
-keep class com.yausername.youtubedl_android.YoutubeDL* { *; }
-keep class com.yausername.youtubedl_android.Stream* { *; }
-keepclassmembers class com.fasterxml.jackson.annotation.** { *; }
-dontwarn com.fasterxml.jackson.**
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod

# Silence unused desktop/optional references
-dontwarn javax.sound.**
-dontwarn de.sciss.jump3r.lowlevel.**
-dontwarn de.sciss.jump3r.Main
-dontwarn org.apache.commons.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn java.beans.**
-dontwarn java.nio.file.**
