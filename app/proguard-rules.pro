-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface

-dontwarn com.google.errorprone.annotations.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn javax.annotation.**
-dontwarn org.checkerframework.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn sun.misc.Unsafe
-dontwarn java.lang.reflect.AnnotatedType
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

-keepattributes SourceFile,LineNumberTable

-keep class com.netease.nimlib.** { *; }
-keep class com.netease.nim.** { *; }
-dontwarn com.netease.nimlib.**
-dontwarn com.netease.nim.**
-renamesourcefileattribute SourceFile

# LSPosed 模块入口和状态探针：类名写在 assets/xposed_init 里，方法会被 LSPosed 按名字钩住
-keep class com.olbyine.music.xposed.** { *; }
-dontwarn de.robv.android.xposed.**

# 酷狗本地服务的 JNI 桥接入口：符号名与 kugou_bridge.c 里的 Java_com_olbyine_music_data_KugouNative_* 对应
-keep class com.olbyine.music.data.KugouNative { *; }
