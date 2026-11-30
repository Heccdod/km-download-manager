<div align="center">
  <a href="https://github.com/Heccdod/km-download-manager" target="_blank">
    <img width="180" src="assets/logo/app_logo_with_background.svg" alt="KM Download Manager Logo">
  </a>
</div>
<h1 align="center">KM Download Manager (KMDM)</h1>
<p align="center">
    <a href="https://github.com/Heccdod/km-download-manager/releases/latest"><img alt="GitHub Release" src="https://img.shields.io/github/v/release/Heccdod/km-download-manager?color=brightgreen&label=latest%20release"></a>
    <a href="https://github.com/Heccdod/km-download-manager/actions/workflows/publish.yml"><img alt="Release Build" src="https://img.shields.io/github/actions/workflow/status/Heccdod/km-download-manager/publish.yml?label=build"></a>
    <a href="https://github.com/Heccdod/km-download-manager/blob/master/LICENSE"><img alt="License" src="https://img.shields.io/github/license/Heccdod/km-download-manager?color=blue"></a>
</p>

<a href="https://github.com/Heccdod/km-download-manager/releases/latest" target="_blank">
    <img alt="KM Download Manager Banner" src="assets/banners/app_banner.png"/>
</a>

## 简介 (Introduction)

**KM Download Manager (KMDM)** 是基于开源项目 [AB Download Manager](https://github.com/amir1376/ab-download-manager) 深度优化与定制的跨平台高速下载管理器（Apache-2.0 协议）。

针对日常下载与浏览器接管中的核心痛点进行了底层重构与增强，支持与原版 ABDM **并行共存**，互不冲突。

## 相对上游 ABDM 的核心增强与修复

- **极速启动下载（无需死等文件大小）**：默认解除“加载中禁用添加按钮”阻塞，首次打开弹窗跳过 500ms 防抖并异步提取兜底文件名；重构 HTTP 探针为短超时（`5s / 8s / 12s`）与 30s 单次结果复用缓存，修复服务端不支持 `Range` 或返回未知大小流时的异常中断，做到接近即时开下。
- **彻底根治双弹窗与浏览器强劫持**：主程序端增加同链接已开弹窗置顶复用与 2.5s 防抖保护，并修复 IPC 启动竞态；配合 [KMDM 浏览器扩展](https://github.com/Heccdod/km-download-manager-browser-integration) 的 MV3 单出口接管与“先暂停后无损交还”机制，避免点一次弹出两个窗口，同时显著提升重定向及强校验站点接管成功率。
- **彻底修复 Windows 保存目录错位**：引入严格绝对路径校验与规范化，设置页目录输入框改为本地草稿态（支持完整输入盘符后再校验提交），修复 Windows 分类目录大小写匹配同步问题，且用户手动指定目录后不会被延迟自动分类覆写。
- **下载引擎深度提速（逼近 IDM 体验）**：
  - 使用基于 `FileChannel` 的无锁并发定位写盘（512 KiB 分片独享写缓冲）取代单句柄全局同步锁。
  - 移除每秒阻塞全部写线程的全局 `fsync`，大幅降低高并发磁盘抖动与元数据频繁刷盘开销。
  - 无限速（`0L`）采用零锁快路径，提升网络读缓冲至 64 KiB，并将首次失败重试退避缩短至 250ms。
  - 修复多线程中后期 Work-Stealing 调度丢失与状态竞态问题，并调优 OkHttp 连接池、Socket 接收缓冲与 30s 系统代理缓存。
- **静默下载（仅提示）模式**：可在 **设置 → 浏览器集成** 中开启“静默下载（仅提示）”。开启后，浏览器劫持传入的下载任务会自动静默开始，不再弹出确认或进度大窗，而是在屏幕右下角弹出独立无边框不抢焦点的悬浮通知卡片（显示 **已进行下载 / 文件 / 下载地址**），鼠标悬停自动暂停 6 秒倒计时，点击卡片即可随时呼出下载窗口。

## 独立隔离参数（可与原版共存）

| 项目 | KMDM 独立配置 |
|---|---|
| 应用名称 / 可执行名 | `KM Download Manager` / `KMDownloadManager` |
| 配置与数据目录 | `~/.kmdm` |
| 默认下载保存目录 | `~/Downloads/KMDM` |
| 本地集成监听端口 | `15152` |
| Native Messaging ID | `com.kmdownloadmanager` |

> ⚠️ **注意**：因独立监听端口为 `15152` 且 Native Messaging ID 为 `com.kmdownloadmanager`，请务必搭配使用配套的 [KM Download Manager Browser Integration](https://github.com/Heccdod/km-download-manager-browser-integration) 扩展，不要使用原版应用商店中的旧扩展。

## 安装方式 (Installation)

### 下载安装包

前往 [GitHub Releases](https://github.com/Heccdod/km-download-manager/releases/latest) 下载对应系统（Windows / Linux / macOS）的安装包或绿色压缩包。

### Linux 一键安装脚本

```bash
bash <(curl -fsSL https://raw.githubusercontent.com/Heccdod/km-download-manager/master/scripts/install.sh)
```

### 配套浏览器扩展

请前往 [km-download-manager-browser-integration Releases](https://github.com/Heccdod/km-download-manager-browser-integration/releases/latest) 下载 `chrome.zip`（Chrome / Edge 等 Chromium 内核浏览器）或 `firefox.zip`（Firefox）进行本地安装。

## 界面预览 (Screenshots)

<div align="center">
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/screenshots/app-home_dark.png">
  <source media="(prefers-color-scheme: light)" srcset="./assets/screenshots/app-home_light.png">
  <img alt="App Home Section" src="./assets/screenshots/app-home_dark.png">
</picture>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="./assets/screenshots/app-download_dark.png">
  <source media="(prefers-color-scheme: light)" srcset="./assets/screenshots/app-download_light.png">
  <img alt="App Download Section" src="./assets/screenshots/app-download_dark.png">
</picture>
</div>

## 相关仓库 (Repositories)

| 仓库 | 说明 |
|---|---|
| [Main Application](https://github.com/Heccdod/km-download-manager)（当前仓库） | **KM Download Manager** 桌面主程序 |
| [Browser Integration](https://github.com/Heccdod/km-download-manager-browser-integration) | **KMDM** 配套浏览器扩展（Chrome / Edge / Firefox） |

## 从源码构建 (Build From Source)

1. 克隆本仓库。
2. 下载并配置 [JetBrains Runtime (JBR 25)](https://github.com/JetBrains/JetBrainsRuntime/releases)，并将其加入 `PATH` 或设置 `JAVA_HOME` 环境变量。
3. 在项目根目录执行以下命令打包桌面发行版：

   ```bash
   ./gradlew createReleaseFolderForCi
   ```

4. 构建产物输出路径：

   ```text
   <project_dir>/build/ci-release
   ```

> CI 自动化打包配置可参考 [publish.yml](./.github/workflows/publish.yml)。

## 问题反馈与致谢 (Issues & Credits)

- 遇到任何 Bug 或有功能建议，欢迎在 [GitHub Issues](https://github.com/Heccdod/km-download-manager/issues) 提交反馈。
- 本项目基于 [amir1376/ab-download-manager](https://github.com/amir1376/ab-download-manager) 开发，遵循 [Apache-2.0 License](./LICENSE) 开源协议，感谢原作者及所有开源贡献者的卓越工作。
