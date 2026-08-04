# kotlinx.serialization —— 保留 @Serializable 类生成的序列化器
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}

-keep,includedescriptorclasses class com.freeproxy.tunnel.**$$serializer { *; }
-keepclassmembers class com.freeproxy.tunnel.** {
    *** Companion;
}
-keepclasseswithmembers class com.freeproxy.tunnel.** {
    kotlinx.serialization.KSerializer serializer(...);
}
