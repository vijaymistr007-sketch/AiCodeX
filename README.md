<p align="center">
  <img src="docs/icon-fox.webp" width="112" alt="AiCodex" />
  <h1 align="center">AiCodex</h1>
  <p align="center">
    Android 上的移动编程工作台 · Codex CLI 引擎 · 代码编辑器 · Linux 终端 · Git
    <br />
    <a href="README.md">中文</a> · <a href="README.en.md">English</a>
  </p>
</p>

<p align="center">
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-blue.svg" alt="License GPL-3.0" /></a>
  <img src="https://img.shields.io/badge/Platform-Android-green.svg" alt="Android Platform" />
  <a href="https://github.com/vijaymistr007-sketch/AiCodeX/releases"><img src="https://img.shields.io/github/v/release/vijaymistr007-sketch/AiCodeX?display_name=tag&include_prereleases" alt="Latest Release" /></a>
</p>

---

<p align="center">
  <table>
    <tr>
      <td align="center"><img src="docs/screenshots/splash.jpg" alt="AiCodex 启动页 - 小狐狸" width="270"/></td>
      <td align="center"><img src="docs/screenshots/codex-settings.jpg" alt="AiCodex Codex 设置 - 模型与推理" width="270"/></td>
    </tr>
    <tr>
      <td align="center">启动 · 小狐狸</td>
      <td align="center">Codex 设置</td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/sidebar.jpg" alt="AiCodex 侧边栏 - 工作区与 Codex 工作区" width="270"/></td>
      <td align="center"><img src="docs/screenshots/home.jpg" alt="AiCodex 新会话主页" width="270"/></td>
    </tr>
    <tr>
      <td align="center">侧边栏 · 工作区</td>
      <td align="center">新会话 · 主页</td>
    </tr>
  </table>
</p>

---

## 简介

AiCodex 是运行在 Android 上的移动编程工作台，聊天引擎使用 Codex CLI：内置 Codex CLI 与 Linux 容器终端，AI 能读写文件、执行 Shell 命令、运行构建工具，写代码、调试到构建都在手机本地完成；也可改用远程 SSH 服务器作为执行后端，把手机变成远程项目的移动工作站。

AiCodex 基于开源项目 [AiCode](https://github.com/jieapi/aicode) 修改而来，遵循 GPL-3.0 协议；上游版权与第三方声明保留在 [NOTICE](NOTICE) 中。

## 功能特性

### Codex 引擎

- **Codex CLI 引擎** — 内置 Codex CLI，聊天由 Codex 驱动：流式输出、思考过程实时展示、工具调用与结果卡片
- **模型与推理强度** — 模型选择器支持多供应商模型快切；推理强度可调（none / minimal / low / medium / high / xhigh / max），支持 Fast 模式
- **子代理并行** — 主会话可派生独立上下文的子代理在后台并行调研、审查或对比方案，不阻塞当前对话；支持自定义角色、模型与工具集
- **自动审批与工具授权** — 自动审批开关，逐工具配置授权规则；项目/全局规则参与 Codex 命令与文件审批，DENY 优先
- **Root 工具** — 可选开启 Android Root，按需选择每次确认、工作区只读或完整权限。完整权限下 Root 命令无需逐条确认，同时开启自动审批还会自动发送通过安全检查的浏览器结果，包括外部网页文字、截图和控制台日志。

### 开发环境

- **内置终端与容器** — 基于 Termux 与 PRoot 的本地 Linux 容器，内置 Alpine 镜像，支持导入自定义 rootfs、挂载宿主目录；终端多标签、可后台常驻
- **远程 SSH 模式** — 把远程服务器作为执行后端，命令、文件与终端都作用于远端项目
- **Shizuku 执行后端** — 借助 Shizuku，AI 可在宿主 Android 系统上执行 shell 与 adb 命令（需逐次授权确认）
- **文件树与代码编辑器** — 缩进式文件树点开即进全屏编辑器，支持主流语言语法高亮与 Markdown 预览；AI 回复里的 `文件:行号` 链接可直接跳转到对应行
- **Git 集成** — 可视化管理状态、分支、提交历史、差异与标签，支持暂存与回退改动
- **工作区同步** — 支持 SFTP / FTP 同步，内置 FTP 服务端

### 扩展能力

- **内置浏览器** — 内置多标签 WebView 浏览器，AI 可导航、点击、填表与截图；支持夜间模式与本地文件预览
- **技能与自动记忆** — 支持全局/项目级技能（Skills）与长期记忆，AI 可跨会话复用经验与项目约定
- **MCP 协议** — 支持连接本地（stdio）与远程（HTTP）MCP 服务器，动态扩展 AI 工具能力
- **插件系统（预览）** — 从本地 `.zip` 或内置插件商店安装插件，统一启停与卸载
- **检查点与撤销** — Agent 改代码前自动记录文件快照，可一键回滚代码、对话或两者
- **三种运行模式** — BUILD 正常开发、PLAN 只读规划（工具层拦截写操作）、AUTO 免授权全放行

### 使用体验

- **平板与大屏适配** — 按窗口宽度自适应：宽屏常驻侧边栏，聊天旁并排显示代码或终端；变窄时退回单栏
- **Token 统计** — 按渠道与模型统计用量、估算费用，可下钻查看调用明细
- **外观与语言** — 主题明暗、预设配色、自定义背景图，中英双语界面
- **网络代理** — 支持全局代理与供应商级代理分别配置
- **备份与还原** — 加密导出/导入供应商配置、凭据、聊天历史与工作区文件

## 快速开始

| 项目 | 说明 |
|------|------|
| 系统要求 | Android 8.0+（API 26），arm64-v8a / x86_64 |
| 下载地址 | [GitHub Releases](https://github.com/vijaymistr007-sketch/AiCodeX/releases/latest) |
| 快速上手 | 「设置 → AI 供应商」配模型 →「容器与镜像」选本地或 SSH → 新建会话开始对话 |
| 更新记录 | [Releases](https://github.com/vijaymistr007-sketch/AiCodeX/releases) |

## 与上游的关系

AiCodex 是 [AiCode](https://github.com/jieapi/aicode) 的修改版，遵循 GPL-3.0 协议。上游版权、第三方组件声明与许可证文本保留在 [NOTICE](NOTICE) 与 [LICENSE](LICENSE) 中。

## 反馈与贡献

- **Bug 反馈**：到 [Issues](https://github.com/vijaymistr007-sketch/AiCodeX/issues) 提交，附上复现步骤、设备型号与系统版本
- **功能建议**：欢迎在 [Issues](https://github.com/vijaymistr007-sketch/AiCodeX/issues) 讨论
- **贡献代码**：欢迎提交 [Pull Request](https://github.com/vijaymistr007-sketch/AiCodeX/pulls)

## 致谢

- [AiCode](https://github.com/jieapi/aicode) — 本项目基于其修改
- [OpenCode](https://github.com/anomalyco/opencode) — 终端 AI 编码工具，核心灵感来源
- [Termux](https://github.com/termux/termux-app) — Android 终端模拟器，提供了终端组件与 PRoot 方案
- [Kelivo](https://github.com/Chevey339/kelivo) — 跨平台 LLM 聊天客户端，AI 对话界面设计参考

## 免责声明

AiCodex 按「现状」提供，仅供学习、研究与合法的软件开发用途。严禁将本软件用于任何违法或侵权用途，包括但不限于未经授权入侵、破解、逆向工程他人软件或系统，绕过技术保护措施，窃取或泄露他人数据，传播恶意代码等侵害他人合法权益的行为。

使用者应自行承担使用本软件的全部风险与责任；对于使用者因使用或无法使用本软件而产生的任何损失，以及其利用本软件实施的任何行为及后果，作者与贡献者均不承担任何责任。

若不同意上述声明，请立即停止使用并卸载本软件。

## 开源协议

本项目基于 [GPL-3.0](LICENSE) 协议开源。
