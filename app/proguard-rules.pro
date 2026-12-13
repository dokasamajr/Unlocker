-keep class com.unlocker.app.nativebridge.** { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}
-keepattributes SourceFile,LineNumberTable
