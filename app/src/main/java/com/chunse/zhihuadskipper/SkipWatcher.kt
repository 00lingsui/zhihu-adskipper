package com.chunse.zhihuadskipper

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.IdentityHashMap
import java.util.WeakHashMap

/**
 * 视图树轮询器。
 *
 * 知乎的开屏广告有两种形态：
 *  1. 独立 Activity —— 由 ZhihuAdHook 直接 finish；
 *  2. 在已有界面上叠加一层全屏广告 View，自带「跳过 5」按钮 —— 只能找到按钮点掉。
 *
 * 这一版针对「点了没反应」做了四处加固：
 *
 *  a. **不只扫 Activity 的 decorView。**
 *     有些广告是通过 WindowManager.addView 挂上去的独立窗口，
 *     不在 Activity 视图树里，只扫 decor 永远找不到。改为同时遍历
 *     WindowManagerGlobal 里的所有根视图。
 *
 *  b. **不只认 TextView 文案。**
 *     广告 SDK 的跳过按钮大量是自绘 View 或 ImageView，根本没有文本节点。
 *     现在同时匹配：文案、contentDescription、资源 id 名（tv_skip / iv_close）。
 *
 *  c. **performClick 点不动时有兜底。**
 *     不少跳过按钮的外层容器不可点击，或者只挂了 OnTouchListener，
 *     performClick 会静默返回 false。此时改为派发一次合成的
 *     ACTION_DOWN + ACTION_UP，等价于真实轻点，自绘 View 和 WebView 都能覆盖。
 *
 *  d. **右上角盲点兜底。**
 *     前面全部落空时（按钮是画在画布上的，或者压根是个图片），
 *     在启动后 10 秒内、且检测到广告层存在时，轻点右上角——
 *     开屏广告的跳过按钮几乎都在这个位置。
 */
object SkipWatcher {

    private const val INTERVAL_MS = 250L
    private const val WINDOW_MS = 12_000L
    private const val START_DELAY_MS = 120L
    private const val MAX_DEPTH = 32

    /** 盲点只在进程启动后这段时间内允许，避免误触正常界面 */
    private const val BLIND_WINDOW_MS = 10_000L
    private const val BLIND_COOLDOWN_MS = 900L
    private const val BLIND_MAX_TAPS = 10

    /** 每次点击尝试后的冷却，防止对同一个按钮连点 */
    private const val CLICK_COOLDOWN_MS = 800L

    /** 命中成功后多冷却一会儿，等广告自己关掉 */
    private const val HIT_COOLDOWN_MS = 2_000L

    private val handler: Handler by lazy { Handler(Looper.getMainLooper()) }

    /** Activity -> 本轮 watch 的起始时间戳 */
    private val active = Collections.synchronizedMap(WeakHashMap<Activity, Long>())

    private val processStartAt = SystemClock.elapsedRealtime()

    @Volatile
    private var blindTaps = 0

    @Volatile
    private var lastBlindTapAt = 0L

    @Volatile
    private var lastClickAt = 0L

    @Volatile
    private var lastHitAt = 0L

    // ------------------------------------------------------------ 窗口收集

    private class WmgAccess(
        val clazz: Class<*>,
        val getInstance: java.lang.reflect.Method,
        val roots: java.lang.reflect.Field?,
        val views: java.lang.reflect.Field?
    )

    /** WindowManagerGlobal 的反射句柄，只解析一次 */
    private val wmg: WmgAccess? by lazy {
        try {
            val c = Class.forName("android.view.WindowManagerGlobal")
            val gi = c.getMethod("getInstance")
            val roots = try {
                c.getDeclaredField("mRoots").apply { isAccessible = true }
            } catch (_: Throwable) {
                null
            }
            val views = try {
                c.getDeclaredField("mViews").apply { isAccessible = true }
            } catch (_: Throwable) {
                null
            }
            WmgAccess(c, gi, roots, views)
        } catch (t: Throwable) {
            L.d("WindowManagerGlobal unavailable: ${t.javaClass.simpleName}")
            null
        }
    }

    private val rootViewField: java.lang.reflect.Field? by lazy {
        try {
            Class.forName("android.view.ViewRootImpl")
                .getDeclaredField("mView")
                .apply { isAccessible = true }
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 收集当前进程所有可见窗口的根视图。
     * Activity 的 decorView 放在第一位，优先扫它。
     */
    private fun collectRoots(activity: Activity): List<View> {
        val result = ArrayList<View>(4)
        val seen = Collections.newSetFromMap(IdentityHashMap<View, Boolean>())
        activity.window?.decorView?.let { if (seen.add(it)) result.add(it) }

        val access = wmg ?: return result
        try {
            val instance = access.getInstance.invoke(null) ?: return result
            val list = (access.roots?.get(instance) ?: access.views?.get(instance)) as? List<*>
                ?: return result
            for (item in list) {
                val view: View? = when (item) {
                    is View -> item
                    else -> item?.let { rootViewField?.get(it) as? View }
                }
                if (view != null && seen.add(view)) result.add(view)
            }
        } catch (t: Throwable) {
            L.d("collectRoots failed: ${t.javaClass.simpleName}")
        }
        return result
    }

    // ------------------------------------------------------------ 轮询调度

    fun watch(activity: Activity) {
        val now = SystemClock.elapsedRealtime()
        val startedAt = active[activity]
        if (startedAt != null && now - startedAt < WINDOW_MS) return

        active[activity] = now
        schedule(WeakReference(activity), now + WINDOW_MS)
    }

    private fun schedule(ref: WeakReference<Activity>, deadline: Long) {
        val task = object : Runnable {
            override fun run() {
                val activity = ref.get() ?: return
                if (activity.isFinishing || activity.isDestroyed) return
                if (SystemClock.elapsedRealtime() > deadline) return

                try {
                    tick(activity)
                } catch (t: Throwable) {
                    L.e("SkipWatcher.tick failed", t)
                }

                handler.postDelayed(this, INTERVAL_MS)
            }
        }
        handler.postDelayed(task, START_DELAY_MS)
    }

    private fun tick(activity: Activity) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastClickAt < CLICK_COOLDOWN_MS) return
        if (now - lastHitAt < HIT_COOLDOWN_MS) return

        val roots = collectRoots(activity)
        if (roots.isEmpty()) return

        for (root in roots) {
            val target = findSkipTarget(root, 0)
            if (target != null) {
                L.d(
                    "skip target: cls=${target.javaClass.name} " +
                        "text=\"${textOf(target)}\" desc=\"${target.contentDescription}\" " +
                        "id=${idName(target)}"
                )
                clickView(target)
                return
            }
        }

        maybeBlindTap(roots)
    }

    // ------------------------------------------------------------ 目标查找

    private fun findSkipTarget(root: View, depth: Int): View? {
        if (depth > MAX_DEPTH) return null
        if (root.visibility != View.VISIBLE) return null

        if (matchesSkip(root) && root.isShown && isInSkipZone(root)) {
            return root
        }

        if (root is ViewGroup) {
            val count = root.childCount
            for (i in 0 until count) {
                val child = root.getChildAt(i) ?: continue
                val found = findSkipTarget(child, depth + 1)
                if (found != null) return found
            }
        }
        return null
    }

    private fun matchesSkip(view: View): Boolean {
        if (AdSignatures.looksLikeSkipText(textOf(view))) return true
        val desc = view.contentDescription?.toString()?.trim().orEmpty()
        if (AdSignatures.looksLikeSkipText(desc)) return true
        val id = idName(view)
        if (id.isNotEmpty() && AdSignatures.looksLikeSkipId(id)) return true
        return false
    }

    private fun textOf(view: View): String {
        return (view as? TextView)?.text?.toString().orEmpty()
    }

    private fun idName(view: View): String {
        if (view.id == View.NO_ID) return ""
        return try {
            view.resources.getResourceEntryName(view.id) ?: ""
        } catch (_: Throwable) {
            ""
        }
    }

    /** 跳过按钮一般贴在右上角或右下角，用它过滤掉正文里的同名文字 */
    private fun isInSkipZone(view: View): Boolean {
        val location = IntArray(2)
        view.getLocationOnScreen(location)

        val metrics = view.resources.displayMetrics
        val screenWidth = metrics.widthPixels
        val screenHeight = metrics.heightPixels
        if (screenWidth <= 0 || screenHeight <= 0) return true

        val centerX = location[0] + view.width / 2f
        val centerY = location[1] + view.height / 2f
        return centerX > screenWidth * 0.5f || centerY > screenHeight * 0.62f
    }

    // ------------------------------------------------------------ 点击

    private fun clickView(target: View) {
        lastClickAt = SystemClock.elapsedRealtime()

        // 很多跳过按钮本身不可点，真正响应点击的是外层容器
        val clickable = findClickableAncestor(target) ?: target

        var ok = try {
            clickable.isEnabled && clickable.performClick()
        } catch (_: Throwable) {
            false
        }

        // performClick 对「只挂了 OnTouchListener」或「自绘 View」无效，派发合成轻点
        if (!ok) {
            ok = dispatchTap(clickable)
        }

        if (ok) {
            lastHitAt = SystemClock.elapsedRealtime()
            Ui.toast("已自动跳过广告")
        }
        L.d("click ${target.javaClass.name} -> $ok")
    }

    /** 向上找最近的可点击祖先 */
    private fun findClickableAncestor(view: View): View? {
        var current: View? = view
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isClickable && current.isEnabled) return current
            val parent = current.parent
            current = parent as? View
            depth++
        }
        return null
    }

    private fun dispatchTap(view: View): Boolean {
        return dispatchTapAt(view, view.width / 2f, view.height / 2f)
    }

    /** 在 view 的局部坐标处派发一次完整的轻点 */
    private fun dispatchTapAt(view: View, localX: Float, localY: Float): Boolean {
        return try {
            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, localX, localY, 0)
            val up = MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, localX, localY, 0)
            val handled = view.dispatchTouchEvent(down) or view.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
            handled
        } catch (t: Throwable) {
            L.d("dispatchTap failed: ${t.javaClass.simpleName}")
            false
        }
    }

    // ------------------------------------------------------------ 盲点兜底

    /**
     * 右上角盲点。开屏广告的跳过按钮几乎都在右上角，
     * 当按钮是自绘 / 纯图片、前面的匹配全部落空时，这是最后一道手段。
     */
    private fun maybeBlindTap(roots: List<View>) {
        if (!Config.getBoolean(Config.KEY_BLIND_TAP, true)) return

        val now = SystemClock.elapsedRealtime()
        if (now - processStartAt > BLIND_WINDOW_MS) return
        if (blindTaps >= BLIND_MAX_TAPS) return
        if (now - lastBlindTapAt < BLIND_COOLDOWN_MS) return
        if (now - lastHitAt < HIT_COOLDOWN_MS) return
        if (!hasAdOverlay(roots)) return

        val decor = roots[0]
        val metrics = decor.resources.displayMetrics
        val screenWidth = metrics.widthPixels
        val statusBar = statusBarHeight(decor)

        // 三个候选点，覆盖不同 SDK 的按钮位置
        val points = arrayOf(
            screenWidth - dp(metrics, 40) to statusBar + dp(metrics, 26),
            screenWidth - dp(metrics, 26) to statusBar + dp(metrics, 18),
            screenWidth - dp(metrics, 58) to statusBar + dp(metrics, 38)
        )

        lastBlindTapAt = now
        blindTaps++

        for ((x, y) in points) {
            val view = findViewAt(roots, x.toFloat(), y.toFloat()) ?: continue

            var ok = try {
                view.isEnabled && view.isClickable && view.performClick()
            } catch (_: Throwable) {
                false
            }
            if (!ok) {
                val location = IntArray(2)
                view.getLocationOnScreen(location)
                ok = dispatchTapAt(view, x - location[0].toFloat(), y - location[1].toFloat())
            }

            L.d("blind tap ($x,$y) -> ${view.javaClass.name} ok=$ok")
            if (ok) {
                lastClickAt = SystemClock.elapsedRealtime()
                Ui.toast("已轻点右上角")
                return
            }
        }
    }

    /** 在所有窗口里找坐标处最上层的可见 view */
    private fun findViewAt(roots: List<View>, x: Float, y: Float): View? {
        for (root in roots) {
            val found = findViewAtIn(root, x, y, 0)
            if (found != null) return found
        }
        return null
    }

    private fun findViewAtIn(root: View, x: Float, y: Float, depth: Int): View? {
        if (depth > MAX_DEPTH) return null
        if (root.visibility != View.VISIBLE) return null

        val location = IntArray(2)
        root.getLocationOnScreen(location)
        if (x < location[0] || x > location[0] + root.width) return null
        if (y < location[1] || y > location[1] + root.height) return null

        if (root is ViewGroup) {
            // 从后往前找，取最上层（最后绘制）的子 view
            for (i in root.childCount - 1 downTo 0) {
                val child = root.getChildAt(i) ?: continue
                val found = findViewAtIn(child, x, y, depth + 1)
                if (found != null) return found
            }
        }
        return root
    }

    /** 屏幕上是否存在广告层（类名或 id 名命中广告关键字） */
    private fun hasAdOverlay(roots: List<View>): Boolean {
        for (root in roots) {
            if (hasAdOverlayIn(root, 0)) return true
        }
        return false
    }

    private fun hasAdOverlayIn(view: View, depth: Int): Boolean {
        if (depth > MAX_DEPTH) return false
        if (view.visibility != View.VISIBLE) return false

        if (AdSignatures.looksLikeAdOverlay(view.javaClass.simpleName)) return true
        val id = idName(view)
        if (id.isNotEmpty() && AdSignatures.looksLikeAdOverlay(id)) return true

        if (view is ViewGroup) {
            val count = view.childCount
            for (i in 0 until count) {
                val child = view.getChildAt(i) ?: continue
                if (hasAdOverlayIn(child, depth + 1)) return true
            }
        }
        return false
    }

    // ------------------------------------------------------------ 工具

    private fun dp(metrics: android.util.DisplayMetrics, value: Int): Int {
        return (value * metrics.density + 0.5f).toInt()
    }

    private fun statusBarHeight(view: View): Int {
        val res = view.resources
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else dp(res.displayMetrics, 24)
    }
}
