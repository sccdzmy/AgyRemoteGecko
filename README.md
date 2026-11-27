# AgyRemoteGecko

基于 **Mozilla GeckoView** 内核构建的 Antigravity 远程连接 Android 客户端，解决移动端浏览器/WebView 易重载的问题，并内置 **Google Drive 静默直传 + 自动填入对话** 闭环。

---

## 核心特性

1. **GeckoView 独立渲染内核**
   - 使用 `org.mozilla.geckoview:geckoview-arm64-v8a` 渲染引擎，独立于系统 WebView，配合内置 WebExtension (`app/src/main/assets/agy_ext`) 优化页面交互。
   - `MainActivity` 接管屏幕方向、键盘、分屏与深色模式等配置变更，避免切换状态时重建页面。
   - 支持 **后台保活服务 (`KeepAliveService`)** 开关，切去其他应用时保持进程与连接活跃。
   - 支持 **多设备 URL 书签** 切换与持久化。

2. **Google Drive GMS 静默直传**
   - 基于 Google Play Services `AuthorizationClient` 仅申请 `drive.file` 最小权限，一次授权后续由系统账号静默续期。
   - 自动在 Drive 根目录查找或创建 `Antigravity-Inbox` 文件夹，文件自动加时间戳防重名。
   - 支持 **拍照 / 相册多选 / 任意文件** 上传，也支持通过 Android 系统「分享菜单」直接接收图片或文件。

3. **自动交接闭环**
   - 上传完成后自动拼接提示词并尝试注入当前网页输入框，同时复制到系统剪贴板兜底。

---

## 一、配置 Google Cloud Console（使用 Google Drive 上传功能需完成）

由于 App 直接调用 GMS 的 Google Drive 授权，需要在 Google Cloud Console 中登记包名与签名 SHA-1（无需在代码中硬编码 Client Secret）：

1. 打开 [Google Cloud Console](https://console.cloud.google.com/)，创建一个新项目（或使用已有项目）。
2. 进入 **API 和服务 → 库**，搜索并启用 **Google Drive API**。
3. 进入 **API 和服务 → OAuth 同意屏幕**：
   - 选择 **External（外部）**，填写应用名称（如 `AgyRemoteGecko`）和你的邮箱。
   - 在 **测试用户 (Test users)** 中添加手机上使用的 Google 账号邮箱。
4. 进入 **API 和服务 → 凭据 → 创建凭据 → OAuth 客户端 ID**：
   - 应用类型选择 **Android**。
   - 软件包名称填写：`com.agymac.agyremote.gecko`
   - **SHA-1 证书指纹**：运行以下命令查看本机 debug keystore 的 SHA-1：
     ```bash
     keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android | grep SHA1
     ```

---

## 二、构建 APK

1. 使用 **Android Studio** 打开项目根目录，等待 Gradle 同步完成（仅构建 `arm64-v8a` ABI）。
2. 连接手机（开启 USB 调试）直接点击 Run，或在命令行执行：
   ```bash
   gradle assembleDebug
   adb install -r app/build/outputs/apk/debug/AgyRemoteGecko-v1.0.3-debug.apk
   ```
