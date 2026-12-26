# Keep youtubedl-android runtime & mapper models
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.annotation.** { *; }
-keep class com.fasterxml.jackson.databind.annotation.** { *; }
-dontwarn com.fasterxml.jackson.**
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,Exceptions

# CRITICAL: Apache Commons Compress uses reflection in ExtraFieldUtils static init
# when ZipUtils.unzip() extracts libpython.zip.so on first run!
-keep class org.apache.commons.compress.archivers.zip.** { *; }
-keep class org.apache.commons.io.** { *; }
-keep class * implements org.apache.commons.compress.archivers.zip.ZipExtraField {
    public <init>();
    *;
}
-dontwarn org.apache.commons.**

# Keep jump3r pure-Java MP3 encoder classes
-keep class de.sciss.jump3r.mp3.** { *; }
-keep class de.sciss.jump3r.mpg.** { *; }
-dontwarn javax.sound.**
-dontwarn de.sciss.jump3r.lowlevel.**
-dontwarn de.sciss.jump3r.Main

# Silence optional third-party warnings
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn java.beans.**
-dontwarn java.nio.file.**
