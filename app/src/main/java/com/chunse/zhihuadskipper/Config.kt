package com.chunse.zhihuadskipper

import android.content.SharedPreferences
import android.os.SystemClock
import io.github.libxposed.api.XposedInterface

/**
 * 配置读取（libxposed API 102）。
 *
 * 旧版用 XSharedPreferences 跨进程读模块的 SharedPreferences 文件，
 * 新版统一走 [XposedInterface.getRemotePreferences]——由框架中转，
 * 不需要文件级世界可读权限，也不用手动 reload。
 *
 * 写入侧仍然是模块 app 自己进程里普通的 SharedPreferences（见 MainActivity）。
 * 注意：这里的返回值是**只读**的。
 */
object Config {

    const val PREFS_NAME = "settings"

    const val KEY_SKIP_SPLASH = "skip_splash"
    const val KEY_KILL_AD_ACTIVITY = "kill_ad_activity"
    const val KEY_BLIND_TAP = "blind_tap"
    const val KEY_BLOCK_AD_SDK = "block_ad_sdk"
    const val KEY_TOAST = "toast_enabled"
    const val KEY_LOG = "log_enabled"
    const val KEY_DARK_THEME = "dark_theme"

    @Volatile
    private var prefs: SharedPreferences? = null

    /** 远程偏好可能要走框架中转，轮询每秒读几十次不划算，加 1 秒缓存 */
    private val cache = HashMap<String, Boolean>()
    private var cacheAt = 0L

    fun init(api: XposedInterface) {
        prefs = try {
            api.getRemotePreferences(PREFS_NAME)
        } catch (t: Throwable) {
            // 框架不支持远程偏好（如嵌入式框架）时退化为默认值
            L.e("getRemotePreferences failed", t)
            null
        }
    }

    fun getBoolean(key: String, def: Boolean): Boolean {
        val now = SystemClock.elapsedRealtime()
        synchronized(cache) {
            if (now - cacheAt > CACHE_TTL_MS) {
                cache.clear()
                cacheAt = now
            }
            cache[key]?.let { return it }
        }
        val value = try {
            prefs?.getBoolean(key, def) ?: def
        } catch (t: Throwable) {
            def
        }
        synchronized(cache) { cache[key] = value }
        return value
    }

    private const val CACHE_TTL_MS = 1_000L
}
