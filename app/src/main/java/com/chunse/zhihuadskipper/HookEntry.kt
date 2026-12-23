package com.chunse.zhihuadskipper

import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam

/**
 * Xposed 模块入口（libxposed API 102）。
 *
 * 与旧版 (de.robv.android.xposed) 的差异：
 *  - 入口类不再实现 IXposedHookLoadPackage，而是继承 XposedModule；
 *  - 入口类清单从 assets/xposed_init 挪到 META-INF/xposed/java_init.list；
 *  - 入口类自身就是 XposedInterface（通过继承），可直接调 hook / log / getRemotePreferences，
 *    不需要再持有一个静态的 XposedBridge；
 *  - 使用无参构造函数，由框架反射实例化。
 *
 * 注意：targetApiVersion=102 的模块**禁止**调用任何 legacy de.robv.android.xposed API，
 * 所以 XposedHelpers / XposedBridge / XSharedPreferences 全部不能用，反射要自己写。
 */
class HookEntry : XposedModule() {

    /** 模块被加载进某个进程。知乎是多进程应用，这个方法会在每个进程各跑一次。 */
    override fun onModuleLoaded(param: ModuleLoadedParam) {
        L.api = this
        L.d("module loaded, process=${param.processName}, apiVersion=$apiVersion")
    }

    /**
     * classloader 就绪，可以开始 hook。这是挂载钩子的正确时机。
     * [onPackageLoaded] 时 AppComponentFactory 还没实例化，拿到的可能不是最终 classloader。
     */
    override fun onPackageReady(param: PackageReadyParam) {
        // 只处理知乎；其他进程直接 detach，省掉后续无谓的回调
        if (param.packageName != Const.PACKAGE_ZHIHU) {
            detach()
            return
        }

        L.api = this
        Config.init(this)
        L.d(
            "package ready: ${param.packageName}, apiVersion=$apiVersion, " +
                "framework=$frameworkName $frameworkVersion"
        )

        ZhihuAdHook.install(this, param.classLoader)
    }
}
