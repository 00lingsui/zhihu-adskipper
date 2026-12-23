package com.chunse.zhihuadskipper

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * 在知乎进程里弹 Toast。
 *
 * 存在的意义是自检：模块到底有没有加载进知乎进程，以前只能去翻 LSPosed 日志，
 * 现在打开知乎弹一个「已加载」就一目了然——没弹就是模块没生效
 * （没启用 / 框架版本不够 / 没勾作用域）。
 *
 * 只用 Activity 拿 Context，不碰 ActivityThread 这类隐藏 API。
 */
object Ui {

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var initialized = false

    /** 首个 Activity 出现时调用，同时弹一次加载提示 */
    fun initOnce(activity: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            initialized = true
            appContext = activity.applicationContext
            toast("知乎广告跳过：已加载")
        }
    }

    fun toast(msg: String) {
        if (!Config.getBoolean(Config.KEY_TOAST, true)) return
        val ctx = appContext ?: return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            show(ctx, msg)
        } else {
            main.post { show(ctx, msg) }
        }
    }

    private fun show(ctx: Context, msg: String) {
        try {
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        } catch (_: Throwable) {
        }
    }
}
