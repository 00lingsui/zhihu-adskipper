package com.chunse.zhihuadskipper

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method

/**
 * 知乎广告 Hook 主体（libxposed API 102）。
 *
 * 挂载点选的是 android.app.Instrumentation，而不是 Activity.onCreate。
 * 原因是 XposedBridge.hookAllMethods 只 hook 类自身声明的方法，
 * 直接 hook android.app.Activity#onCreate 拿不到知乎那些子类。
 * Instrumentation.callActivityOnXxx 是所有 Activity 生命周期的必经之路，
 * 一次 hook 全量覆盖。
 *
 * 新 API 下没有 XposedHelpers，方法查找改用原生反射；
 * 拦截模型也变了：不再是 beforeHookedMethod / afterHookedMethod 两段式，
 * 而是一个 Hooker lambda，通过 chain.proceed() 放行原方法。
 */
object ZhihuAdHook {

    private const val HOOK_ID_ON_CREATE = "zhihu_instrumentation_callActivityOnCreate"
    private const val HOOK_ID_ON_RESUME = "zhihu_instrumentation_callActivityOnResume"
    private const val HOOK_ID_ON_NEW_INTENT = "zhihu_instrumentation_callActivityOnNewIntent"

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var installed = false

    fun install(api: XposedInterface, classLoader: ClassLoader) {
        if (installed) return
        installed = true

        hookOnCreate(api, classLoader)
        hookOnResume(api, classLoader)
        hookOnNewIntent(api, classLoader)

        if (Config.getBoolean(Config.KEY_BLOCK_AD_SDK, false)) {
            AdSdkBlocker.install(api, classLoader)
        }
    }

    // ---------------------------------------------------------------- hooks

    private fun hookOnCreate(api: XposedInterface, cl: ClassLoader) {
        val method = findMethod(
            cl, "android.app.Instrumentation", "callActivityOnCreate",
            Activity::class.java, Bundle::class.java
        ) ?: return

        try {
            api.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(HOOK_ID_ON_CREATE)
                .intercept { chain ->
                    onActivityVisible(activityFrom(chain))
                    // 必须放行，否则知乎的 Activity 根本创建不出来
                    chain.proceed()
                }
            L.d("hooked Instrumentation#callActivityOnCreate")
        } catch (t: Throwable) {
            L.e("hook callActivityOnCreate failed", t)
        }
    }

    private fun hookOnResume(api: XposedInterface, cl: ClassLoader) {
        val method = findMethod(
            cl, "android.app.Instrumentation", "callActivityOnResume",
            Activity::class.java
        ) ?: return

        try {
            api.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(HOOK_ID_ON_RESUME)
                .intercept { chain ->
                    onActivityVisible(activityFrom(chain))
                    chain.proceed()
                }
            L.d("hooked Instrumentation#callActivityOnResume")
        } catch (t: Throwable) {
            L.e("hook callActivityOnResume failed", t)
        }
    }

    /**
     * 热启动的关键链路：知乎主界面是 singleTask，
     * 从桌面点图标回来走的是 onNewIntent，不会重新 onCreate / onResume，
     * 广告就是在这个时机被加载出来的。
     */
    private fun hookOnNewIntent(api: XposedInterface, cl: ClassLoader) {
        val method = findMethod(
            cl, "android.app.Instrumentation", "callActivityOnNewIntent",
            Activity::class.java, Intent::class.java
        ) ?: return

        try {
            api.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId(HOOK_ID_ON_NEW_INTENT)
                .intercept { chain ->
                    val activity = activityFrom(chain)
                    L.d("onNewIntent: ${activity?.javaClass?.name}")
                    onActivityVisible(activity)
                    chain.proceed()
                }
            L.d("hooked Instrumentation#callActivityOnNewIntent")
        } catch (t: Throwable) {
            L.e("hook callActivityOnNewIntent failed", t)
        }
    }

    // --------------------------------------------------------------- 逻辑

    private fun onActivityVisible(activity: Activity?) {
        if (activity == null) return
        try {
            val className = activity.javaClass.name

            // 把每个 Activity 的类名都记下来：知乎的广告页类名是混淆的，
            // 真机日志里看到不认识的类名，加进 AdSignatures 就能命中
            L.d("activity visible: $className")

            // 首个 Activity 出现 = 模块确实加载进了知乎进程，弹提示自检
            Ui.initOnce(activity)

            // 策略一：独立广告页，直接 finish
            val killEnabled = Config.getBoolean(Config.KEY_KILL_AD_ACTIVITY, true)
            if (killEnabled && AdSignatures.isAdActivity(className)) {
                L.d("ad activity detected, finishing: $className")
                mainHandler.post { finishQuietly(activity) }
                return
            }

            // 策略二：叠加式广告 / 自绘跳过按钮，轮询视图树 + 右上角盲点
            if (Config.getBoolean(Config.KEY_SKIP_SPLASH, true)) {
                SkipWatcher.watch(activity)
            }
        } catch (t: Throwable) {
            L.e("onActivityVisible failed", t)
        }
    }

    @Suppress("DEPRECATION")
    private fun finishQuietly(activity: Activity) {
        try {
            activity.finish()
            activity.overridePendingTransition(0, 0)
        } catch (t: Throwable) {
            L.e("finish ad activity failed", t)
        }
    }

    // --------------------------------------------------------------- 工具

    /** 从拦截链里取第一个参数并转成 Activity */
    private fun activityFrom(chain: XposedInterface.Chain): Activity? {
        return try {
            chain.getArg(0) as? Activity
        } catch (t: Throwable) {
            null
        }
    }

    /** 原生反射查找声明的方法，找不到返回 null 而不是抛异常 */
    private fun findMethod(
        cl: ClassLoader,
        className: String,
        methodName: String,
        vararg paramTypes: Class<*>
    ): Method? {
        return try {
            val clazz = Class.forName(className, false, cl)
            val method = clazz.getDeclaredMethod(methodName, *paramTypes)
            method.isAccessible = true
            method
        } catch (t: Throwable) {
            L.d("method not found: $className#$methodName (${t.javaClass.simpleName})")
            null
        }
    }
}
