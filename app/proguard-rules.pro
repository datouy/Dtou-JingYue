# ── Dtou 静阅（JingYue）入口与框架 ─────────────────────────────────
-keep class com.dtou.hook.DtouModule { *; }
-keep class com.dtou.hook.ui.MainActivity { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, Exceptions

# libxposed API 由框架在运行期提供
-dontwarn io.github.libxposed.**
-keep class io.github.libxposed.** { *; }

# ── DexKit：JNI 按类名/签名回调，不能混淆 ───────────────────────────
-keep class org.luckypray.dexkit.** { *; }
-keep class com.google.flatbuffers.** { *; }
-dontwarn org.luckypray.dexkit.**

