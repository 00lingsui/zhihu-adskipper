package com.chunse.zhihuadskipper

import android.util.Log
import io.github.libxposed.api.XposedInterface

/**
 * 日志封装。
 *
 * API 102 起不能再调 XposedBridge.log()，改为通过 XposedInterface.log()，
 * 由框架决定最终落到哪里（LSPosed 会转进自己的日志页 / logcat）。
 *
 * 模块 app 自己进程里 [api] 为 null，此时所有日志静默丢弃，不会抛异常。
 */
object L {

    private const val TAG = "ZhihuAdSkipper"

    @Volatile
    var api: XposedInterface? = null

    fun d(msg: String) {
        // 调试日志默认开，可在设置里关掉；错误日志始终输出
        if (!Config.getBoolean(Config.KEY_LOG, true)) return
        try {
            api?.log(Log.DEBUG, TAG, msg)
        } catch (_: Throwable) {
        }
    }

    fun e(msg: String) {
        try {
            api?.log(Log.ERROR, TAG, msg)
        } catch (_: Throwable) {
        }
    }

    fun e(t: Throwable) {
        try {
            api?.log(Log.ERROR, TAG, "exception", t)
        } catch (_: Throwable) {
        }
    }

    fun e(msg: String, t: Throwable) {
        e(msg)
        e(t)
    }
}
