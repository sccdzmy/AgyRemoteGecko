# AgyRemoteGecko (v1.0.4)

基于 **Mozilla GeckoView 128 ESR (arm64-v8a)** 独立浏览器内核封装的 Android Antigravity 远程连接客户端，解决移动端 PWA 切后台频繁重载问题，并深度适配 **小米澎湃 OS 4（Android 17）**。

---

## 核心特性

- **独立 Firefox GeckoView 内核 + HTTP/3 调优**：彻底脱离手机系统 WebView 碎片化限制。
- **内置双向 WebExtension (`agy_ext`)**：
  - 自动隐藏左上角 `Skip to main content` 并拦截误触，防止遮挡返回键或重置实例路由；
  - 支持 SPA 侧滑返回上一级（整词匹配 `\bback\b` 并严格排除 `Send feedback` 误触），顶层双滑 `moveTaskToBack` 后台保活不销毁会话。
- **澎湃 OS 4 超级岛保活**：通过 `POST_PROMOTED_NOTIFICATIONS` + `IMPORTANCE_DEFAULT` 静音渠道 + `android.requestPromotedOngoing` 点亮系统超级岛实时计时器。
- **双通道文件上传**：
  - 网页原生 `+ → Files` 对接澎湃 OS「安全访问」多选选择器，自动先复制到本地缓存保留扩展名，彻底解决 GeckoView 子进程读图报 `failed to process image`；
  - 顶栏云朵按钮 + 系统「分享菜单」支持 GMS 静默授权直传 Google Drive (`Antigravity-Inbox/`) 并自动填入对话。
- **下载与全面屏体验**：Google Drive 及外部下载自动跳转系统外部浏览器（避免 `.bin` 误判）；透明导航栏 + 关闭系统灰底实现底部无缝沉浸。

---

## 实测工程发现与踩坑总结（Redmi K80 Pro / 澎湃 OS 4 / Clash）

1. **内核对比（Android System WebView vs GeckoView vs Chrome PWA）**
   - 在弱网/代理环境下，**GeckoView 独立内核的连接稳定性明显优于 Android 系统 WebView**；
   - Android 系统 WebView 切网后容易在失效的 HTTP/2 死连接上卡顿，且无法通过激进劫持 `visibilitychange` 解决（屏蔽 `visibilitychange` 会阻断前端正常的 RPC 重连机制，导致对话和插件一直转圈）。
2. **GeckoView HTTP/3 调优关键发现（v1.0.0 → v1.0.4）**
   - 在 `geckoview-config.yaml` 中开启 `network.http.http3.enable: true`、`network.http.http3.retry_different_ip_family: true` 与 `network.http.tcp_keepalive.short_lived_connections: true` **显著提升了连接成功率**；
   - 但同时开启 `enable_0rtt: true` 与 `long_lived_connections: true` 在 Clash NAT 超时后容易产生半开僵死连接，因此 **`v1.0.4` 保留 HTTP/3 与双栈回退、关闭 `0-RTT` 与长连接保活** 作为最佳平衡点。
3. **澎湃 OS 4 超级岛（Android 17 Live Updates）适配要点**
   - 必须声明 `POST_PROMOTED_NOTIFICATIONS` 权限；
   - 通知渠道重要性**不能为 `IMPORTANCE_LOW`**（必须 `IMPORTANCE_DEFAULT` 配合静音无震动），否则系统直接拒绝上岛；
   - 澎湃 4 超级岛卡片会过滤 `RemoteInput` 输入框按钮，因此精简为纯「保活计时器 + 停止保活」最稳定。
4. **澎湃 OS「安全访问」多选文件选择器兼容**
   - 澎湃 OS 多选模式将文件 URI 放在 `Intent.clipData` 而非 `Intent.data`；
   - GeckoView 独立子进程无法直接读取临时 `content://` 权限，必须先复制到 App 私有 `cacheDir/shared/` 并补全文件扩展名再回调 `PromptDelegate.onFilePrompt`，否则网页会报 `failed to process image`。
5. **底部全面屏沉浸**
   - `Scaffold` 默认自带 `navigationBars` insets，若内部再叠加 `.navigationBarsPadding()` 会产生双重底部白条；需设置 `contentWindowInsets = WindowInsets(0, 0, 0, 0)` + `isNavigationBarContrastEnforced = false` + 透明 `SystemBarStyle`。

---

## 本地构建

```bash
cd AgyRemoteGecko
# 确保 local.properties 指向本机 Android SDK (compileSdk 35)
./gradlew assembleDebug
```

产物路径：`app/build/outputs/apk/debug/AgyRemoteGecko-v1.0.4-debug.apk`
