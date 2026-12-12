# Hi Music — Android WebView 播放器

把 https://hi-music-share.pages.dev/player 打包成安卓 APP，使用 WebView 实现。

## 功能特性

| 特性 | 说明 |
|---|---|
| 后台播放 | 不暂停 WebView timer，切到后台音乐继续播放 |
| 免手势自动播放 | `mediaPlaybackRequiresUserGesture = false`，进入页面即可播放 |
| 返回键导航 | 优先网页内后退，到头才退出 APP |
| 下拉刷新 | SwipeRefreshLayout |
| 加载进度条 | 顶部 3dp 细线 |
| 文件上传 | `onShowFileChooser` → 系统文件选择器 |
| 下载支持 | 走系统 DownloadManager |
| 外链跳转 | 站外链接用系统浏览器打开 |
| 深链接 | 点击 hi-music-share.pages.dev 链接可直接唤起 APP |
| 沉浸式安全区 | 适配状态栏 / 导航栏 / 键盘 |
| 锁屏控制 | 注入 `navigator.mediaSession`，锁屏/通知栏显示歌名、封面、播放/暂停/快进/上一首/下一首 |
| 后台保活 | 真实播放状态驱动的前台服务 + PARTIAL WakeLock |
| 国产 ROM 适配 | 电池优化白名单引导 + 荣耀/OPPO 自启动设置跳转 |
| 麦克风/摄像头 | 页面请求时才申请权限 |

## 荣耀 Magic8 Pro / OPPO Find X8 必读

这两台是 **Android 15 + MagicOS 9 / ColorOS 15**，后台管理比原生安卓激进得多。
**只靠代码无法保证后台播放**，必须完成以下设置：

### 首次启动时

APP 会弹窗引导你完成两步（只需做一次）：

1. **忽略电池优化** —— 系统弹窗点「允许」
2. **自启动 / 后台管理** —— 在打开的设置页里允许本应用后台运行

### 荣耀 Magic8 Pro（MagicOS 9）手动检查

```
设置 → 应用 → 应用启动管理 → 找到 Hi Music
  ① 「自动管理」改为关闭
  ② 手动勾选：允许自启动、允许关联启动、允许后台活动
设置 → 电池 → 更多电池设置 → 休眠时保持网络连接 → 始终
设置 → 应用 → Hi Music → 耗电管理 → 允许后台高耗电
```

### OPPO Find X8（ColorOS 15）手动检查

```
设置 → 电池 → 应用耗电管理 → Hi Music → 允许后台运行 / 允许自启动
设置 → 应用管理 → Hi Music → 耗电管理 → 关闭「智能后台管控」
设置 → 应用管理 → Hi Music → 电池 → 不受限制
最近任务卡片 → 长按 Hi Music → 锁定（防止一键清理杀掉）
```

### 验证后台播放

1. 播放一首歌
2. 按 Home 键回桌面 → 应该继续播放
3. 锁屏 → 应该继续播放，锁屏界面显示播放控制
4. 等待 5–10 分钟（国产 ROM 的冻结通常在息屏后 1–5 分钟触发）
5. 在最近任务里划掉 APP → 应该继续播放（`stopWithTask="false"`）

### 如果还是被中断

按顺序排查：

| 现象 | 原因 | 处理 |
|---|---|---|
| 息屏 1–5 分钟后停 | 电池优化未加白 | 重进 APP，确认弹窗已同意 |
| 划掉任务卡后停 | 自启动未开 | 荣耀/OPPO 自启动设置里打开 |
| 一直正常但锁屏后 30 分钟停 | 系统深度休眠 | 开启「休眠保持网络」，或改用有线耳机触发媒体会话 |
| 通知栏没有控制条 | 通知权限未给 | 设置 → 应用 → Hi Music → 通知 → 允许 |

## 目录结构

```
my-music/
├── settings.gradle.kts
├── build.gradle.kts
├── gradle.properties
├── gradle/wrapper/gradle-wrapper.properties
└── app/
    ├── build.gradle.kts
    ├── proguard-rules.pro
    └── src/main/
        ├── AndroidManifest.xml
        ├── java/com/himusic/player/MainActivity.kt
        └── res/
            ├── drawable/ic_launcher_foreground.xml
            ├── mipmap/ic_launcher.xml            (API 24-25 回退图标)
            ├── mipmap-anydpi-v26/ic_launcher.xml (自适应图标)
            └── values/{strings,themes,colors}.xml
```

## 如何构建

### 方式一：Android Studio（推荐）

1. Android Studio → **File → Open** → 选择 `D:\learning\my-music` 目录
2. 等待 Gradle Sync 完成（会自动下载 Gradle 8.9 与依赖）
3. 连接手机（开启 USB 调试）或启动模拟器
4. 点击 ▶ **Run 'app'**

### 方式二：命令行

```powershell
# 首次需要生成 gradle wrapper jar（本仓库未附带二进制 jar）
# 已装 Gradle 8.9 时：
gradle wrapper

# 构建 Debug APK
.\gradlew assembleDebug

# 构建 Release APK（已配置 debug 签名，可直接安装）
.\gradlew assembleRelease
```

产物路径：

```
app\build\outputs\apk\debug\app-debug.apk
app\build\outputs\apk\release\app-release.apk
```

用 `adb install app\build\outputs\apk\debug\app-debug.apk` 安装到手机。

> 注意：仓库里没有 `gradlew` / `gradle-wrapper.jar` 二进制文件。
> 用 Android Studio 打开时会自动补齐；命令行构建请先执行一次 `gradle wrapper`。

## 关键配置说明

### 1. 自动播放（音乐播放器核心）

```kotlin
mediaPlaybackRequiresUserGesture = false
```

没有这一行，WebView 会阻止没有用户手势的音频播放，进入页面点播放没声音。

### 2. 后台继续播放

```kotlin
override fun onPause() {
    super.onPause()
    webView.onPause()   // 只暂停渲染，不调用 pauseTimers()
}
```

**不要**在 `onPause` 里调用 `webView.pauseTimers()`，否则切后台音乐立刻停。

如果发现锁屏后音乐被系统杀掉，可在 `MainActivity` 里加前台服务，
或改用 `android:foregroundServiceType="mediaPlayback"` 的 Service 承载 WebView（复杂方案，一般不必）。

### 3. 修改目标网址

`MainActivity.kt` 底部：

```kotlin
private const val START_URL = "https://hi-music-share.pages.dev/player"
private const val SITE_HOST = "hi-music-share.pages.dev"
```

同时同步 `AndroidManifest.xml` 里 `<data android:host="...">` 的深链接 host。

### 4. 上架 / 正式签名

`app/build.gradle.kts` 的 release 用了 debug 签名方便直接安装。
正式发布请替换为自己的 keystore：

```kotlin
signingConfigs {
    create("release") {
        storeFile = file("your.keystore")
        storePassword = "***"
        keyAlias = "***"
        keyPassword = "***"
    }
}
```

## 已知限制

- **锁屏控制依赖 DOM 猜测**：站点是第三方页面，`Media Session` 的元数据（歌名/歌手/封面）
  是通过常见 CSS class 与 `aria-label` 推测的（`song-title`、`track-name`、`[aria-label*="下一"]` 等）。
  如果站点结构特殊，锁屏可能显示 fallback 的 `document.title` 或 "Hi Music"。
  播放/暂停/快进**一定可用**；上一首/下一首是「点击页面按钮」的实现，找不到按钮时无效。
- **DRM 内容**：WebView 不支持 Widevine L1 的某些组合，若站点有 DRM 需改用 ExoPlayer。
- **页面改版**：站点是外部页面，结构变化可能影响体验；本 APP 只做容器，不做内容解析。
- **国产 ROM 保活**：MIUI / ColorOS / OriginOS 有额外后台策略，前台服务仍可能被杀。
  首次验证建议用接近原生的机型（Pixel / 三星）。

## 后续可选增强

1. **离线缓存**：加 `ServiceWorkerController` + 自定义 `WebResourceResponse` 缓存音频文件。
2. **原生播放条**：用 `JavascriptInterface` 双向通信，在 APP 底部画原生 mini player。
3. **ExoPlayer 方案**：如果站点提供音频直链 API，用 Media3/ExoPlayer 播放体验更好。
4. **启动图**：加 `androidx.core:splashscreen` 做品牌启动动画。
