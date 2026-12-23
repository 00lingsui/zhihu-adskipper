package com.chunse.zhihuadskipper

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/**
 * 模块设置界面。
 *
 * 刻意用原生 android.app.Activity + 原生控件，不引 appcompat：
 * 一个 Xposed 模块的设置页只是几个开关，用 framework 主题和 Switch 完全够，
 * 省下的是一整个 androidx 框架（约 5MB dex）。
 *
 * 界面分四块：
 *  1. 运行状态卡片 —— 自检知乎 / LSPosed 是否就位，省得用户自己猜；
 *  2. 快捷操作 —— 强杀知乎、打开框架管理器、复制诊断信息；
 *  3. 功能开关（广告跳过 / 实验选项）；
 *  4. 深浅两套主题，通过 setTheme() 切换，布局里颜色全写成 ?attr/xxx。
 *
 * 这里读写的是模块自己进程的 SharedPreferences，
 * 知乎进程通过 XposedInterface.getRemotePreferences 读取同一份数据。
 */
class MainActivity : Activity() {

    /** 可能的管理器包名，逐个探测 */
    private val managerPackages = arrayOf("org.lsposed.manager")

    private val sp: SharedPreferences by lazy {
        getSharedPreferences(Config.PREFS_NAME, MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // 必须在 setContentView 之前，否则布局用旧主题的属性 inflate
        applyTheme()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindSwitch(R.id.switch_skip_splash, Config.KEY_SKIP_SPLASH, true)
        bindSwitch(R.id.switch_kill_ad_activity, Config.KEY_KILL_AD_ACTIVITY, true)
        bindSwitch(R.id.switch_blind_tap, Config.KEY_BLIND_TAP, true)
        bindSwitch(R.id.switch_block_ad_sdk, Config.KEY_BLOCK_AD_SDK, false)
        bindSwitch(R.id.switch_toast, Config.KEY_TOAST, true)
        bindSwitch(R.id.switch_log, Config.KEY_LOG, true)
        bindThemeSwitch()

        bindActions()
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        // 用户可能刚装好知乎或框架，回来时刷新一次状态
        refreshStatus()
    }

    // ------------------------------------------------------------ 主题

    private fun applyTheme() {
        val dark = sp.getBoolean(Config.KEY_DARK_THEME, false)
        setTheme(if (dark) R.style.Theme_ZhihuAdSkipper_Dark else R.style.Theme_ZhihuAdSkipper)
    }

    // ------------------------------------------------------------ 开关

    private fun bindSwitch(viewId: Int, key: String, defaultValue: Boolean) {
        // 用 as 强转而不是 findViewById<Switch>，因为泛型重载是 API 26 才加的
        val switch = findViewById(viewId) as Switch
        switch.isChecked = sp.getBoolean(key, defaultValue)
        switch.setOnCheckedChangeListener { _, isChecked ->
            sp.edit().putBoolean(key, isChecked).apply()
        }
    }

    /** 深色主题开关：切换后立即重建 Activity，让新主题生效 */
    private fun bindThemeSwitch() {
        val switch = findViewById(R.id.switch_dark_theme) as Switch
        switch.isChecked = sp.getBoolean(Config.KEY_DARK_THEME, false)
        switch.setOnCheckedChangeListener { _, isChecked ->
            sp.edit().putBoolean(Config.KEY_DARK_THEME, isChecked).apply()
            recreate()
        }
    }

    // ------------------------------------------------------------ 状态自检

    /**
     * 刷新状态卡片。
     * 这些信息全部来自 PackageManager，不依赖跨进程通信——
     * 模块在知乎进程里的运行状态没法直接读回来（远程文件 API 是只读的），
     * 所以「是否生效」用 Toast 自检，这里只负责环境层面的就绪判断。
     */
    private fun refreshStatus() {
        val zhihuVersion = packageVersion(Const.PACKAGE_ZHIHU)
        val managerVersion = managerPackages.firstNotNullOfOrNull { packageVersion(it) }
        val ready = zhihuVersion != null && managerVersion != null

        val dot = findViewById(R.id.status_dot) as View
        dot.setBackgroundResource(if (ready) R.drawable.dot_ok else R.drawable.dot_warn)

        val title = findViewById(R.id.status_title) as TextView
        title.setText(if (ready) R.string.status_ok else R.string.status_warn)

        val detail = findViewById(R.id.status_detail) as TextView
        detail.text = buildString {
            appendLine(
                if (zhihuVersion != null) {
                    getString(R.string.status_zhihu_installed, zhihuVersion)
                } else {
                    getString(R.string.status_zhihu_missing)
                }
            )
            appendLine(
                if (managerVersion != null) {
                    getString(R.string.status_manager_installed, managerVersion)
                } else {
                    getString(R.string.status_manager_missing)
                }
            )
            appendLine(getString(R.string.status_module, BuildConfig.VERSION_NAME))
            append(getString(R.string.status_confirm))
        }

        val footer = findViewById(R.id.footer) as TextView
        footer.text = "v${BuildConfig.VERSION_NAME} · Android ${android.os.Build.VERSION.RELEASE}" +
            " (API ${android.os.Build.VERSION.SDK_INT}) · ${android.os.Build.MANUFACTURER}" +
            " ${android.os.Build.MODEL}"
    }

    /** 取已安装应用的版本名，没装返回 null */
    private fun packageVersion(pkg: String): String? {
        return try {
            val info = packageManager.getPackageInfo(pkg, 0)
            // 不用 versionCode：API 28 起已废弃，versionName 足够做展示
            info.versionName ?: "未知版本"
        } catch (_: PackageManager.NameNotFoundException) {
            null
        }
    }

    // ------------------------------------------------------------ 快捷操作

    private fun bindActions() {
        (findViewById(R.id.btn_force_stop) as View).setOnClickListener { forceStopZhihu() }
        (findViewById(R.id.btn_open_manager) as View).setOnClickListener { openManager() }
        (findViewById(R.id.btn_copy) as View).setOnClickListener { copyDiagnostics() }
    }

    /**
     * 强杀知乎进程。改完开关后必须杀一次再打开，hook 才会重新装载——
     * 以前要自己去系统设置里划掉知乎，现在一键搞定。
     */
    private fun forceStopZhihu() {
        if (packageVersion(Const.PACKAGE_ZHIHU) == null) {
            toast(getString(R.string.toast_zhihu_missing))
            return
        }
        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
            am.killBackgroundProcesses(Const.PACKAGE_ZHIHU)
            toast(getString(R.string.toast_force_stop_done))
        } catch (t: Throwable) {
            toast(getString(R.string.toast_force_stop_failed, t.javaClass.simpleName))
        }
    }

    /** 跳转到 LSPosed 管理器，方便启用模块 / 勾作用域 */
    private fun openManager() {
        for (pkg in managerPackages) {
            val intent: Intent? = packageManager.getLaunchIntentForPackage(pkg)
            if (intent != null) {
                startActivity(intent)
                return
            }
        }
        toast(getString(R.string.toast_manager_missing))
    }

    /** 把版本、开关、设备信息复制到剪贴板，反馈问题时直接粘贴 */
    private fun copyDiagnostics() {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (cm == null) {
            toast("剪贴板不可用")
            return
        }
        val text = buildDiagnostics()
        cm.setPrimaryClip(ClipData.newPlainText("知乎广告跳过诊断", text))
        toast(getString(R.string.toast_copied))
    }

    private fun buildDiagnostics(): String = buildString {
        appendLine("== 知乎广告跳过 v${BuildConfig.VERSION_NAME} ==")
        appendLine("模块包名：${Const.MODULE_PACKAGE}")
        appendLine("接口：libxposed API 102（需 LSPosed 2.1.0 及以上）")
        appendLine("作用域：com.zhihu.android（staticScope 已锁定）")
        appendLine("知乎：${packageVersion(Const.PACKAGE_ZHIHU)?.let { "v$it" } ?: "未安装"}")
        appendLine(
            "框架：${managerPackages.firstNotNullOfOrNull { packageVersion(it) }
                ?.let { "LSPosed v$it" } ?: "未检测到"}"
        )
        appendLine("系统：Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
        appendLine("机型：${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        appendLine(
            "开关：自动跳过=${on(Config.KEY_SKIP_SPLASH)}，" +
                "拦截广告页=${on(Config.KEY_KILL_AD_ACTIVITY)}，" +
                "右上盲点=${on(Config.KEY_BLIND_TAP)}，" +
                "屏蔽SDK=${on(Config.KEY_BLOCK_AD_SDK)}，" +
                "提示=${on(Config.KEY_TOAST)}，" +
                "日志=${on(Config.KEY_LOG)}"
        )
        append("备注：打开知乎若弹出「已加载」Toast 即模块生效；广告仍在请附上 LSPosed 日志中 ZhihuAdSkipper 标签的内容")
    }

    private fun on(key: String): String {
        return if (sp.getBoolean(key, true)) "开" else "关"
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
