# Aegis 浏览器（Aegis Browser）

一款面向安卓端的超轻量全功能浏览器，采用**自研 Chromium WebView 兼容内核**、**米侠风格极简单手 UI**、**Chrome & Edge 双商店 CRX 扩展运行时**与**专业级多环境指纹反检测引擎**，Release 正式版安装包仅 **~3 MB**（解压安装后远低于 80 MB 限制）。

---

## 核心特性

### 1. 米侠风格极简单手界面（全简体中文）
- **极简宫格主页（Speed Dial）**：新标签页展示居中搜索栏、4 列快捷导航（内置 Google / Bing / GitHub / Chrome 商店 / Edge 商店 / BrowserLeaks / Pixelscan / CreepJS）并实时同步用户书签。
- **单手底栏操作**：经典底栏 5 键布局（返回 / 前进 / 主页 / 数字方框多窗口 / 九宫格菜单）+ 极薄地址胶囊（支持顶栏/底栏切换）。
- **三页九宫格工具箱**：底部弹出「常用」「工具箱」「指纹与扩展」三页四列网格菜单，高频功能一键直达。
- **紧凑列表 / 网格多窗口**：支持普通窗口与无痕窗口切换、标签分组、标签搜索、固定保护与恢复最近关闭标签。
- **全局夜间模式**：菜单一键切换深色主题，界面与网页同步进入护眼夜间模式。

### 2. Chrome & Microsoft Edge 扩展支持
- **双商店直装**：支持直接输入或浏览 **Chrome 应用商店**与 **Microsoft Edge 加载项商店**页面，自动识别扩展 ID 并弹出「一键安装」横幅。
- **本地安装**：支持导入本地 `.crx`（CRX2 / CRX3 原生解析）、`.zip` 扩展包及 `.user.js` 油猴脚本。
- **兼容运行时**：
  - 完整解析 Manifest V2 / V3（含 `_locales` 国际化、`content_scripts`、`action`/`browser_action`、`options_page`、`declarative_net_request`）。
  - 拦截并托管 `chrome-extension://<id>/...` 虚拟资源。
  - 注入 `chrome.*` / `browser.*`（`runtime`、`storage.local/sync`、`tabs`、`i18n`、`scripting`）与 `GM_*` 油猴 API 桥接层。
  - 支持应用内独立弹窗（Popup）与选项页（Options）。

### 3. 专业级指纹浏览器能力
- **多环境独立配置（Profile）**：无限创建/克隆/随机化虚拟设备环境，支持 Android / iOS / Windows Chrome / Windows Edge / macOS / Linux 预设，切换环境自动完成 Cookie 隔离快照与代理切换。
- **Document-Start 确定性指纹伪装**（基于环境 Seed 的 Mulberry32 PRNG，同环境跨会话一致、异环境互不碰撞）：
  - **Navigator & Client Hints**：UA、Platform、Language、CPU 核心数、设备内存、DNT、`webdriver=false`。
  - **Canvas 2D / WebGL & WebGL2 / AudioContext**：支持 `NOISE`（确定性微噪声）/ `BLOCK` / `OFF` 三模式，自定义 WebGL Vendor & Renderer。
  - **WebRTC 防泄露**：支持 `DISABLED`（禁用）/ `ALTERED`（改写公网 IP）/ `REAL`。
  - **时区 / 屏幕 / DPR / ClientRects / 字体枚举 / Battery / MediaDevices** 全面伪装与 `Function.prototype.toString` 原生隐身保护。
- **独立代理与 Cookie 管理**：每环境独立配置 `DIRECT / HTTP / HTTPS / SOCKS5` 代理与延迟测速，支持 JSON 及 Netscape 格式 Cookie 导入导出。

### 4. 主流市场浏览器全功能
- **广告与追踪拦截盾（AdBlock & Tracker Shield）**：内置广告与追踪器拦截规则、元素隐藏 CSS、站点白名单与地址栏实时拦截计数。
- **增强工具**：阅读模式、网页翻译、电脑版 UA 切换、页内查找、网页截图、保存为 PDF、二维码生成与分享。
- **数据与安全**：书签管理（支持 Netscape HTML 导入导出）、按环境隔离的历史记录、系统下载管理、AES-256-GCM 加密密码库（含强密码生成器）、整机配置 JSON 备份与恢复。

---

## 技术栈与体积控制（严格 ≤ 80 MB）

| 模块 | 选型 |
| --- | --- |
| 开发语言 | Kotlin 2.0.21 |
| 界面框架 | Jetpack Compose（BOM `2024.12.01`）+ Material 3 |
| 浏览器内核 | Android System WebView + `androidx.webkit` 1.12.1 |
| 本地存储 | Room 2.6.1 + DataStore Preferences 1.1.1 |
| 安全加密 | `androidx.security:security-crypto`（AES-256-GCM） |
| 网络与二维码 | OkHttp 4.12.0 + `kotlinx.serialization` 1.7.3 + ZXing Core 3.5.3 |
| 构建与压缩 | AGP 8.7.3 + Gradle 8.11.1 + R8 Full Mode + 资源压缩 |

**体积优化策略**：
- 复用系统 Chromium WebView 内核，零冗余 `.so` 原生库；
- 开启 R8 Full Mode 代码混淆与资源收缩，仅保留 `en` 与 `zh-rCN` 语言资源；
- GitHub Actions 每次构建自动解压 APK 校验压缩体积与解压后体积均 `< 80 MB`。

---

## 本地构建与 CI/CD 发布

### 本地编译（需 JDK 17 与 Android SDK）
```bash
# 运行全部单元测试并编译 Debug / Release APK
./gradlew testDebugUnitTest assembleDebug assembleRelease
```

### 正式签名配置
配置以下环境变量（或在 GitHub 仓库 Settings → Secrets 中配置）：
- `RELEASE_KEYSTORE_BASE64`（CI 中自动解码为 `RELEASE_STORE_FILE`）
- `RELEASE_STORE_PASSWORD`
- `RELEASE_KEY_ALIAS`
- `RELEASE_KEY_PASSWORD`

### GitHub Actions 自动构建与 Release
- 推送至 `main` 分支：自动运行全部单元测试、编译双版本 APK、执行 `apksigner` 验签与 80 MB 体积门禁校验并上传构建产物。
- 推送 `v*` 标签（如 `v1.2.0`）：在校验通过后自动发布 GitHub Release 并附带正式签名版 APK。

---

## 开源参考致谢
本项目在架构设计与功能实现上参考了社区优秀开源浏览器的实践思路，包括 **Kiwi Browser**、**Cromite**、**Via / 米侠浏览器交互范式**、**SmartCookieWeb**、**FOSS Browser** 以及 **CreepJS / BrowserLeaks** 指纹检测标准。
