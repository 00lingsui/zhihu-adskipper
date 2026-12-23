package com.chunse.zhihuadskipper

import io.github.libxposed.api.XposedInterface

/**
 * 第三方广告 SDK 初始化屏蔽（实验特性）。
 *
 * 思路：让 SDK 初始化直接返回，广告请求自然失败，知乎拿不到广告就
 * 不会展示开屏页。
 *
 * 注意：这些类名/方法名随 SDK 版本变化，类不存在时会静默跳过，
 * 属于"能中就赚、不中也不影响主流程"的兜底手段，默认关闭。
 */
object AdSdkBlocker {

    private data class Rule(val className: String, val methodName: String)

    private val RULES = listOf(
        // 穿山甲 / Pangle
        Rule("com.bytedance.sdk.openadsdk.TTAdSdk", "init"),
        Rule("com.bytedance.sdk.openadsdk.TTAdSdk", "start"),
        // 优量汇 / GDT
        Rule("com.qq.e.comm.managers.GDTADManager", "initWith"),
        Rule("com.qq.e.comm.managers.GDTADManager", "init"),
        // 快手
        Rule("com.kwad.sdk.KWAdSDK", "init"),
        // Mintegral
        Rule("com.mbridge.msdk.out.MBridgeSDK", "init"),
        Rule("com.mbridge.msdk.out.MBridgeSDK", "initWithAppId")
    )

    fun install(api: XposedInterface, classLoader: ClassLoader) {
        for (rule in RULES) {
            applyRule(api, classLoader, rule)
        }
    }

    private fun applyRule(api: XposedInterface, classLoader: ClassLoader, rule: Rule) {
        try {
            val clazz = Class.forName(rule.className, false, classLoader)
            val method = clazz.declaredMethods.firstOrNull { it.name == rule.methodName } ?: return

            api.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .setId("adsdk_block_${rule.className}_${rule.methodName}")
                // 不调 proceed，直接返回 null，把整个初始化吞掉
                .intercept { null }

            L.d("ad-sdk rule installed: ${rule.className}#${rule.methodName}")
        } catch (t: Throwable) {
            // 类不存在 / 签名变化，直接跳过
            L.d("ad-sdk rule skipped (${rule.className}#${rule.methodName}): ${t.javaClass.simpleName}")
        }
    }
}
