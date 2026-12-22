# PeerBanHelper-Android

为 [PBH-BTN/PeerBanHelper](https://github.com/PBH-BTN/PeerBanHelper) 打造的极简 Android 外壳应用，将闲置的 64 位旧安卓手机改造成 7×24 小时运行的低功耗局域网 BT 反吸血守护节点。

## 核心特点

- **零侵入主项目**：不修改 PeerBanHelper 主仓库代码，首次启动自动从 [PBH-BTN/PeerBanHelper Releases](https://github.com/PBH-BTN/PeerBanHelper/releases) 拉取官方跨平台包 `PeerBanHelper_<version>.zip`（已内置 `sqlite-jdbc-*-natives-android.jar`），并支持一键更新与版本回滚。
- **合规绕过 Android 10+ W^X 限制**：在独立进程（`:pbh_core`）的前台服务中，通过精简 C/JNI 胶水层（`libpbh_launcher.so`）`dlopen` 加载 Android ARM64 OpenJDK 25 的 `libjli.so` 并调用 `JLI_Launch()`，直接兼容 Android 8.0–15+（`targetSdkVersion 35`）。
- **零重绘业务界面**：主界面内置 `WebView` 直接加载本地 `http://127.0.0.1:9898`，完整复用 PeerBanHelper 原生 Vue WebUI，顶部栏仅提供启停、局域网地址复制、日志与设置。
- **旧手机 7×24 保活**：内置 `ForegroundService` 常驻通知、`PARTIAL_WAKE_LOCK`、`WifiLock`、开机自启、系统电池优化白名单入口与电池高温（≥42°C）提醒。

## 硬件与系统要求

- **CPU 架构**：`arm64-v8a`（64 位安卓手机）
- **Android 版本**：Android 8.0 (API 26) 及以上
- **内存**：建议 4 GB 及以上（最低 3 GB，默认 `-Xmx512M` 可在设置中调整）
- **存储空间**：约 350 MB 可用空间（JRE 25 + PBH 核心 + GeoIP 与 SQLite 数据）

## 本地构建

```bash
./gradlew testDebugUnitTest
./gradlew assembleDebug
```

构建产物位于 `app/build/outputs/apk/debug/`。

## GitHub Actions CI/CD

- `.github/workflows/ci.yml`：每次 Push / PR 自动执行单元测试、编译 `libpbh_launcher.so` 与 Debug APK，并校验 APK 内 `arm64-v8a` 原生库。
- `.github/workflows/release.yml`：推送 `v*` Tag 或手动触发时自动构建 Release APK 并发布 GitHub Release（配置 `ANDROID_KEYSTORE_BASE64`、`ANDROID_KEYSTORE_PASSWORD`、`ANDROID_KEY_ALIAS`、`ANDROID_KEY_PASSWORD` Secrets 即可启用自动签名）。

## 许可证

与上游 PeerBanHelper 保持一致，采用 GPL-3.0 许可证。
