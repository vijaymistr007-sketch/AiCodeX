<p align="center">
  <img src="docs/icon-fox.webp" width="112" alt="AiCodex" />
  <h1 align="center">AiCodex</h1>
  <p align="center">
    Mobile coding workbench for Android · Codex CLI engine · Code editor · Linux terminal · Git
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
      <td align="center"><img src="docs/screenshots/splash.jpg" alt="AiCodex splash - fox mascot" width="270"/></td>
      <td align="center"><img src="docs/screenshots/codex-settings.jpg" alt="AiCodex Codex settings - models and reasoning" width="270"/></td>
    </tr>
    <tr>
      <td align="center">Splash · Fox Mascot</td>
      <td align="center">Codex Settings</td>
    </tr>
    <tr>
      <td align="center"><img src="docs/screenshots/sidebar.jpg" alt="AiCodex sidebar - workspace and Codex workspace" width="270"/></td>
      <td align="center"><img src="docs/screenshots/home.jpg" alt="AiCodex new session home" width="270"/></td>
    </tr>
    <tr>
      <td align="center">Sidebar · Workspace</td>
      <td align="center">New Session · Home</td>
    </tr>
  </table>
</p>

---

## Overview

AiCodex is a mobile coding workbench for Android powered by the Codex CLI chat engine: it bundles Codex CLI with a Linux container and terminal, so the AI can read and write files, run shell commands and run build tools — writing, debugging and building all happen on-device. A remote SSH server can also serve as the execution backend, turning your phone into a mobile workstation for remote projects.

AiCodex is a modified version of the open-source [AiCode](https://github.com/jieapi/aicode) project, licensed under GPL-3.0. Upstream copyright and third-party notices are retained in [NOTICE](NOTICE).

## Features

### Codex Engine

- **Codex CLI engine** — Built-in Codex CLI drives the chat: streaming output, live reasoning display, tool call and result cards
- **Models & reasoning effort** — Model picker for quick switching across providers; reasoning effort adjustable (none / minimal / low / medium / high / xhigh / max), with Fast mode
- **Parallel subagents** — Spawn subagents with their own isolated context to research, review or compare approaches in the background without blocking the current chat; custom roles, models and tool sets supported
- **Auto-approve & tool permissions** — Auto-approve toggle and per-tool authorization rules; project/global rules participate in Codex command and file approvals, DENY first
- **Root tools** — Choose per-command confirmation, read-only workspace access, or full Android Root access. Full access runs Root commands without individual prompts. With auto-approve also enabled, browser results that pass safety checks go directly to Codex, including external page text, screenshots and console logs.

### Development Environment

- **Built-in Terminal & Container** — A local Linux container built on Termux and PRoot with a built-in Alpine image; supports custom rootfs images and host directory mounts; multi-tab terminals that can stay alive in the background
- **Remote SSH Mode** — Use a remote SSH server as the execution backend: commands, files and terminal all act on the remote project
- **Shizuku backend** — With Shizuku, the AI can run shell and adb commands on the host Android system (requires per-call approval)
- **File tree & code editor** — An indented file tree that opens files in a full-screen editor with syntax highlighting for mainstream languages and Markdown preview; `file:line` links in AI replies jump straight to that line
- **Git Integration** — Visual management of status, branches, commit history, diffs and tags, plus staging/discarding changes
- **Workspace Sync** — SFTP / FTP synchronization with a built-in FTP server

### Extensibility

- **Built-in browser** — A multi-tab WebView browser the AI can drive to navigate, click, fill forms and take screenshots; supports night mode and local file previews
- **Skills & Auto Memory** — Global/project-level skills and long-term memory let the AI reuse experience and project conventions across sessions
- **MCP Protocol** — Connect to local (stdio) or remote (HTTP) MCP servers to dynamically extend AI tool capabilities
- **Plugin system (preview)** — Install plugins from a local `.zip` or the built-in plugin store, with unified enable/disable and uninstall
- **Checkpoints & Undo** — Snapshots are recorded before the agent edits code; one-tap rollback of code, chat history, or both
- **Three run modes** — BUILD for normal development, PLAN for read-only planning (writes blocked at the tool layer), AUTO to approve everything without prompts

### Experience

- **Tablet & large screen** — Layout adapts to window width: a persistent sidebar on wide screens with code or terminal beside the chat, falling back to a single pane when narrow
- **Token stats** — Usage and cost estimates per provider and model, with a drill-down into individual calls
- **Appearance & language** — Light/dark themes, preset color schemes, custom background images, and a bilingual (Chinese/English) UI
- **Network proxy** — Configure a global proxy and per-provider proxies separately
- **Backup & Restore** — Encrypted export/import of provider configs, credentials, chat history and workspace files

## Getting Started

| Item | Description |
|------|-------------|
| System requirements | Android 8.0+ (API 26), arm64-v8a / x86_64 |
| Download | [GitHub Releases](https://github.com/vijaymistr007-sketch/AiCodeX/releases/latest) |
| Quick start | Settings → AI Vendors to add a model → Container & Images to pick local or SSH → new session and chat |
| Changelog | [Releases](https://github.com/vijaymistr007-sketch/AiCodeX/releases) |

## Relationship to Upstream

AiCodex is a modified version of [AiCode](https://github.com/jieapi/aicode), licensed under GPL-3.0. Upstream copyright, third-party component notices and license texts are retained in [NOTICE](NOTICE) and [LICENSE](LICENSE).

## Feedback & Contribution

- **Bug reports**: open an [Issue](https://github.com/vijaymistr007-sketch/AiCodeX/issues) with reproduction steps, device model and OS version
- **Feature requests**: discuss your ideas in [Issues](https://github.com/vijaymistr007-sketch/AiCodeX/issues)
- **Contributing**: submit a [Pull Request](https://github.com/vijaymistr007-sketch/AiCodeX/pulls)

## Acknowledgements

- [AiCode](https://github.com/jieapi/aicode) — the upstream project this repository is based on
- [OpenCode](https://github.com/anomalyco/opencode) — Terminal-based AI coding tool, the core inspiration for this project
- [Termux](https://github.com/termux/termux-app) — Android terminal emulator, provided terminal components and PRoot solution
- [Kelivo](https://github.com/Chevey339/kelivo) — Cross-platform LLM chat client, AI conversation UI design reference

## Disclaimer

AiCodex is provided "as is", for learning, research and lawful software development only. Using it for any illegal or infringing purpose is strictly prohibited, including but not limited to unauthorized access to, cracking or reverse engineering of others' software or systems, circumventing technological protection measures, stealing or leaking others' data, or distributing malicious code.

You bear all risks and responsibility for your use of this software. The authors and contributors shall not be liable for any loss arising from your use of, or inability to use, this software, nor for any act you perform using it or its consequences.

If you do not agree with this disclaimer, please stop using the software and uninstall it immediately.

## License

This project is licensed under [GPL-3.0](LICENSE).
