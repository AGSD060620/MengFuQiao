# Keep serialization models & Room entities/DAOs for R8 release shrinking
-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations
-keep class com.ricardo.mengfuqiao.core.crypto.** { *; }
-keepclassmembers class com.ricardo.mengfuqiao.core.crypto.** { *; }
-keep class com.ricardo.mengfuqiao.data.db.** { *; }
-keepclassmembers class com.ricardo.mengfuqiao.data.db.** { *; }
-keep class com.ricardo.mengfuqiao.autofill.** { *; }
-keepclassmembers class com.ricardo.mengfuqiao.autofill.** { *; }
-keep class * extends androidx.room.RoomDatabase
-keepclassmembers class * implements kotlinx.serialization.KSerializer {
    public static final ** INSTANCE;
}
