# ============================================================
# libxposed API 102 模块必需的 R8 规则
# ============================================================

# api 源码里的注解类在运行期不存在，仅编译期使用
-dontwarn io.github.libxposed.annotation.**

# 入口类被混淆后，R8 会自动改写 java_init.list 里记录的类名。
# 少了这一条，混淆后 LSPosed 按原类名找不到入口，模块静默失效。
-adaptresourcefilecontents META-INF/xposed/java_init.list

# 保留 XposedModule 子类的无参构造函数（框架靠反射实例化入口）。
# allowobfuscation 表示类名可以改——配合上面的 adaptresourcefilecontents 是安全的，
# 这样其他业务类仍可被正常裁剪。
-keep,allowoptimization,allowobfuscation public class * extends io.github.libxposed.api.XposedModule {
    public <init>();
}

# api 库由框架提供，不要警告它内部的实现细节
-dontwarn io.github.libxposed.api.**

# ============================================================
# Kotlin
# ============================================================
-dontwarn kotlin.**
-keepclassmembers class **$WhenMappings {
    <fields>;
}
