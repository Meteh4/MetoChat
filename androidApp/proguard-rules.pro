# MetoChat release keep rules (R8).
#
# The defaults (proguard-android-optimize.txt) plus each library's consumer
# rules cover most of the graph. What is written here is only what R8 cannot
# see: reflectively-instantiated classes, serializer lookups, and entry
# points whose absence fails silently at runtime (no push, dead widgets).
# If a crash appears only in release, check this file and the mapping output
# (androidApp/build/outputs/mapping/release/mapping.txt) before anything else.

# Keep line numbers so release stack traces stay readable in logcat while
# debugging on a device (no mapping file is uploaded anywhere yet).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes Signature,InnerClasses

# kotlinx.serialization: Supabase DTOs and saved-state routes are decoded via
# generated serializers and the serializer() lookup; keep both.
-if @kotlinx.serialization.Serializable class * {
    <methods>;
}
-keepclassmembers class <1> {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class * implements kotlinx.serialization.Serializable {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class * implements kotlinx.serialization.Serializable {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Room: MetoDatabase_Impl is instantiated reflectively (Class.forName on
# "<database>_Impl") and entities are mapped by their declared fields.
-keep class * extends androidx.room.RoomDatabase {
    <init>(...);
}
-keep @androidx.room.Entity class * {
    *;
}

# Koin (android): conservative keep. Part of the graph resolves through
# reflection-backed lookups; keeping the names costs a few KB.
-keep class org.koin.** {
    *;
}

# Manifest entry points: R8 keeps these automatically, spelled out because a
# wrong/missing keep here means no push notifications or dead widgets rather
# than a build error.
-keep class com.metoly.metochat.push.MetoFirebaseMessagingService {
    <init>(...);
}
-keep class com.metoly.metochat.push.NotificationActionReceiver {
    <init>(...);
}
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver {
    <init>(...);
}
-keep class com.metoly.metochat.widget.WidgetRefreshReceiver {
    <init>(...);
}
