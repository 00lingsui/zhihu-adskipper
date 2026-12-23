# AGENTS.md — zhihu-adskipper

- 项目：知乎去广告 Xposed 模块（Kotlin，libxposed API 102）。
- 目录：`app/`（源码）、`gradle/`、`build.gradle.kts`、`settings.gradle.kts`、`gradle.properties`、`.github/`（CI）、`signing/`（固定签名）。
- 构建：GitHub Actions `.github/workflows/build.yml`（push main / 打 `v*` tag / 手动触发，产物在 Actions artifact）；本地需自备 JDK 17 + Android SDK 34 + Gradle 8.9 后执行 `gradle assembleDebug`（本机 `.toolchain/` 已移除）。
- 签名：`signing/debug.keystore.b64`（alias `androiddebugkey`，口令 `android`），CI 还原到 `~/.android/debug.keystore` 并用 `apksigner` 校验证书 SHA-256 `bf901e853551613bff4298efecd9c493ce31a20af2b22227dd7d87868dd0e006`；与历史 APK 同一签名，勿替换（详见 `signing/README.md`）。
- 不提交：`.gradle/`、`build/`、`local.properties`、`*.apk`（已在 `.gitignore`）。
- 本地最新产物：`知乎广告跳过-1.0.1-debug.apk`（旧版已清理）。
- 远端：`github.com/00lingsui/zhihu-adskipper`（public）。
