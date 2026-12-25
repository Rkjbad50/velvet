# R8 rules. Most are NewPipe's (https://github.com/TeamNewPipe/NewPipe/blob/dev/app/proguard-rules.pro):
# the extractor runs YouTube's player JavaScript through Rhino, which works by reflection.

# R8 obfuscation enabled for smaller APKs and stronger Play Protect posture.
# Archive app/build/outputs/mapping/release/mapping.txt with releases to deobfuscate stack traces.

## NewPipeExtractor
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-dontwarn org.schabi.newpipe.**
-keepclassmembers class * extends com.google.protobuf.GeneratedMessageLite {
    <fields>;
}

## Rhino and its script engine
-keep class org.mozilla.javascript.* { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.javascript.engine.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-keep class javax.script.** { *; }
-dontwarn javax.script.**
-keep class jdk.dynalink.** { *; }
-dontwarn jdk.dynalink.**

## OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**

-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    !static !transient <fields>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
}

## Our saved library (kotlinx.serialization)
-keep,includedescriptorclasses class com.velvet.app.**$$serializer { *; }
-keepclassmembers class com.velvet.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.velvet.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}
