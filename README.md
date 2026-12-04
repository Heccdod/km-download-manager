<div align="center">
  <a href="https://github.com/Heccdod/km-download-manager" target="_blank">
    <img width="168" src="assets/logo/app_logo_with_background.svg" alt="KM Download Manager Logo">
  </a>
</div>

<h1 align="center">KM Download Manager (KMDM)</h1>

<p align="center">
  <a href="https://github.com/Heccdod/km-download-manager/releases/latest"><img alt="GitHub Release" src="https://img.shields.io/github/v/release/Heccdod/km-download-manager?color=10b981&label=latest%20release"></a>
  <a href="https://github.com/Heccdod/km-download-manager/actions/workflows/publish.yml"><img alt="Release Build" src="https://img.shields.io/github/actions/workflow/status/Heccdod/km-download-manager/publish.yml?label=build"></a>
  <a href="https://github.com/Heccdod/km-download-manager/blob/master/LICENSE"><img alt="License" src="https://img.shields.io/github/license/Heccdod/km-download-manager?color=3b82f6"></a>
</p>

<p align="center">
  <a href="https://github.com/Heccdod/km-download-manager/releases/latest" target="_blank">
    <img alt="KM Download Manager Banner" src="assets/banners/app_banner.png"/>
  </a>
</p>

## 项目简介

**KM Download Manager (KMDM)** 是一款面向 Windows / Linux / macOS 的跨平台高速多线程下载管理器（基于 Kotlin Multiplatform & Compose Desktop 构建，遵循 Apache-2.0 协议）。

本项目基于开源项目 **AB Download Manager** 进行了深度重构与功能进化，在**极速分片引擎、IDM 级计划任务、站点规则与并发限流、HLS/DASH 媒体嗅探与解密、浏览器扩展深度融合以及艺术主题定制**等维度完成了全面升级，同时保持独立数据目录与监听端口，支持与上游原版并行共存或一键无缝迁移。

---

## 十大核心强化特性

1. **IDM 级无锁高速下载引擎**
   - 采用 `FileChannel` 并发定位写盘配合每分片 `512 KiB` 独立写缓冲，替代原版单句柄全局写锁，并移除每秒全局 `fsync` 阻塞。
   - 无限速（`0L`）采用零锁快路径；读取缓冲提升至 `64 KiB`，首错退避缩短至 `250 ms`；修复中后期 Work-Stealing 竞态，并优化 OkHttp 连接池、Socket 接收缓冲与 `30 s` 系统代理缓存。

2. **极速启下与未知大小流式优化**
   - 基于 Java 25 `AOTCache` 与异步预热实现极速启动；默认解除“加载中禁用添加按钮”，首次弹出添加窗口跳过 `500 ms` 防抖并异步提取兜底文件名，支持扩展响应元信息零 RTT 预热。
   - HTTP 探针采用短超时（`5s / 8s / 12s`）与 `30 s` 单次结果缓存复用；支持开放区间 `Range` 兼容非标准左闭右开服务端、不可续传动态小文件自动降级重下，修复服务端不支持 `Range` 时的盲分片/未知大小流式下载中断问题，并保护服务端 `Content-Disposition` 真实文件名不被 URL 尾段覆盖。

3. **根治双弹窗与浏览器强劫持机制**
   - 桌面端同链接弹窗自动置顶复用（含 `2.5 s` 防抖）与 IPC 启动同步；配套 [KMDM 浏览器扩展](https://github.com/Heccdod/km-download-manager-browser-integration) 在 MV3 下收敛为单出口 `downloads.onCreated` 接管、`3 s` URL 去重与“先暂停后无损交还”策略，接管后实时补擦除记录并短暂抑制下载浮层气泡，彻底根除双弹窗并覆盖重定向链、`cookieStoreId`、`Referer` 与 `filename*=`。
   - 遇到 HTTP 403 / 站方风控质询拒绝时，自动弹出「交给浏览器下载」与「一键关闭该站点自动捕获」快捷入口，并将站点规则双向同步至浏览器扩展。

4. **全能计划任务中心与右键单任务计划**
   - 计划队列支持**每周循环 / 单次指定日期**、随软件启动自动开启队列、每队列最大重试次数，以及完成后**自动打开文件、退出 KMDM 或跨平台关机/休眠/睡眠（支持倒计时确认弹窗）**。
   - 任务列表右键菜单新增「设置任务计划」，支持对等待中或**正在进行中的任务**单独设定延时/定时启动与暂停。

5. **内嵌站点管理与引擎级并发限流**
   - 新增「站点管理」面板，支持**精确域名 / 通配符 / 路径前缀**规则，统一配置网站账号密码、自定义 HTTP Header、User-Agent、线程数、限速及扩展捕获/浮动条开关。
   - 引擎底层原生接入站内并发任务上限（`maxConcurrentDownloads`）：当某站点并发达到上限时，自动跳过并安全保留排队任务而不删除或报错，避免网盘/资源站触发风控封禁。

6. **浏览器扩展深度融合与双向配置同步**
   - 桌面端新增「配置」页面，将剪贴板监视、默认 UA 预设下拉、系统启动与托盘、文件后缀过滤、暂缓/强制捕获快捷键及媒体浮动条参数全部归并至桌面端管理，并经本地同步接口与 Chrome / Edge / Firefox 扩展实时双向对齐。
   - 浏览器工具栏弹窗精简为「扩展总开关 + 当前站点快速规则（即时保存同步至 KMDM）+ 当前页嗅探媒体列表 + 一键下载本页全部链接」。

7. **强力流媒体嗅探、HLS 解密与现代磨砂玻璃浮动条**
   - 桌面端 HLS 引擎支持全程透传防盗链 Header/Cookie、Master Playlist 自动择优、`fMP4`（`#EXT-X-MAP`）与 **AES-128-CBC 分片解密**，批量添加页支持资源分类筛选。
   - 扩展端采用 Shadow DOM 隔离的**现代磨砂玻璃媒体浮动条**（自适应浅/深色主题，支持完整/迷你双模式、拖拽移动、全屏自动隐藏），全面支持 HLS、MPEG-DASH（`.mpd`）、`Content-Range` 大文件精准识别及 DOM 媒体兜底嗅探。

8. **四开关精细化通知与不抢焦点悬浮卡片**
   - 将原版单一提示拆分为 4 个互不干扰的独立开关：「下载进度弹窗」「下载完成弹窗」「下载开始悬浮提示」「下载结束悬浮提示」。
   - Windows 下采用无黑边圆角独立悬浮卡片与 120Hz Win32 DWM 丝滑入退场动效，不抢当前焦点，`3 s` 自动隐藏并附带底部进度条（鼠标悬停暂停），点击直接呼出任务窗口；同时新增静默捕获下的「同名文件已存在（替换 / 新文件 / 跳过）」悬浮卡片即时决策。

9. **LX Music 美学一体主题与独立双栏主题编辑器**
   - 换装全新 **V6-Neon《超频棱镜 · 曜石霓光》**全端品牌图标；内置 5 套一体艺术主题（水墨烟岚、静夜孤月、月华桂影、青岚微风、绯云暖灯）。
   - 配备**独立可缩放双栏主题编辑器**（配色方案 18 槽位实时预览 + 主题背景支持导入本地图片、透明度/模糊度/可读性遮罩调节）与可自定义配色/图标的彩色功能栏。

10. **ABDM 一键安全迁移与 Windows 路径可靠性加固**
    - 内置一键从原版 ABDM 迁移工具，只读拷贝历史下载、分类与设置（端口自动由 `15151` 避让迁移至 `15152`），并在更改默认下载目录时支持跨盘迁移历史文件。
    - 彻底修复 Windows 下路径错位与分类目录大小写匹配问题，升级默认 UA 至 Chrome/134 并优化 SemVer 更新检测与本地安装包热更新。

---

## 独立隔离参数（与原版互不冲突）

| 项目 | KMDM 默认配置 |
|---|---|
| 应用名称 / 可执行文件 | `KM Download Manager` / `KMDownloadManager` |
| 配置与数据目录 | `~/.kmdm` |
| 默认下载保存目录 | `~/Downloads/KMDM` |
| 本地集成监听端口 | `15152` |
| Native Messaging ID | `com.kmdownloadmanager` |

> ⚠️ 请务必搭配配套的 [KM Download Manager Browser Integration](https://github.com/Heccdod/km-download-manager-browser-integration) 扩展使用，切勿混用商店版原版扩展。

---

## 界面预览 (Screenshots)

<div align="center">

#### 主界面 · 深色艺术主题「静夜孤月」
<img alt="KMDM 主界面 - 深色艺术主题「静夜孤月」" src="assets/screenshots/kmdm-home-dark.png" width="88%">

#### 主界面 · 浅色艺术主题「青岚微风」
<img alt="KMDM 主界面 - 浅色艺术主题「青岚微风」" src="assets/screenshots/kmdm-home-light.png" width="88%">

#### 独立双栏主题配色与背景编辑器（Verdant Breeze）
<img alt="KMDM 独立双栏主题配色与背景编辑器" src="assets/screenshots/kmdm-theme-editor.png" width="84%">

#### 设置中心「配置」与浏览器下载捕获同步
<img alt="KMDM 设置中心配置与浏览器下载捕获同步" src="assets/screenshots/kmdm-settings-config.png" width="84%">

#### 高速多线程下载进度窗口 & 静默捕获同名文件悬浮卡片
<p align="center">
  <img alt="KMDM 高速多线程下载进度窗口" src="assets/screenshots/kmdm-download-progress.png" width="48%">
  &nbsp;
  <img alt="KMDM 静默捕获同名文件悬浮卡片（替换 / 新文件 / 跳过）" src="assets/screenshots/kmdm-duplicate-toast.png" width="48%">
</p>

</div>

---

## 安装与使用

### 1. 桌面端主程序
前往 [GitHub Releases](https://github.com/Heccdod/km-download-manager/releases/latest) 下载对应平台（Windows / Linux / macOS）的安装包或绿色免安装压缩包。

Linux 一键安装脚本：
```bash
bash <(curl -fsSL https://raw.githubusercontent.com/Heccdod/km-download-manager/master/scripts/install.sh)
```

### 2. 配套浏览器扩展
前往 [km-download-manager-browser-integration Releases](https://github.com/Heccdod/km-download-manager-browser-integration/releases/latest)（或仓库本地编译产物 `dist/chrome.zip`、`dist/firefox.zip`）获取扩展包并在浏览器扩展页加载启用，首次连接后将自动与 KMDM 桌面端完成配置与站点规则同步。

---

## 相关仓库

| 仓库 | 说明 |
|---|---|
| [km-download-manager](https://github.com/Heccdod/km-download-manager) | **KM Download Manager** 桌面主程序（当前仓库） |
| [km-download-manager-browser-integration](https://github.com/Heccdod/km-download-manager-browser-integration) | **KMDM** 配套浏览器扩展（Chrome / Edge / Firefox） |

---

## 从源码构建

1. 克隆本仓库。
2. 安装 **JetBrains Runtime (JBR 25)** 并配置 `JAVA_HOME` 或加入系统 `PATH`。
3. 在仓库根目录执行打包命令：
   ```bash
   ./gradlew createReleaseDistributable
   ```
   如需生成带 Java 25 `AOTCache` 预热缓存的 Windows / 桌面分发包，可执行：
   ```bash
   ./gradlew :desktop:app:postReleaseDistributable
   ```
   （或使用 CI 聚合任务 `./gradlew createReleaseFolderForCi`）

> 完整 CI 自动化工作流配置可参考 [publish.yml](./.github/workflows/publish.yml)。

---

## 致谢与开源协议

- 本项目基于 [amir1376/ab-download-manager](https://github.com/amir1376/ab-download-manager) 进行二次开发与深度强化，衷心感谢原作者 AmirHossein Abdolmotallebi 及所有上游开源贡献者的卓越奠基工作。
- 本项目遵循 [Apache-2.0 License](./LICENSE) 开源协议。
