# ServerManage (OpsKnowledge SFTP)

一款基于 **Java 21 + JavaFX 21** 构建的单进程 Windows 运维桌面应用，集 **Linux SSH/SFTP 文件管理**、**交互式 SSH 终端与实时状态/带宽监控**、**个人升级运维知识库（SQLite + 本地 RAG）**、**多模型 AI 知识助手** 以及 **双主题 + Wallpaper Engine 动态壁纸玻璃拟态外观** 于一体。

## 立即下载（Windows 免 Java 安装包）

无需预先安装 Java，下载后双击即可完成安装（支持自定义安装路径、创建桌面/开始菜单快捷方式、免管理员权限安装与卸载）：

- **Windows 10 / 11 (x64) 单文件安装包**：[**下载 ServerManage-1.0.0.exe (113.12 MB)**](https://github.com/liuguoyu001/ServerManage/releases/download/v1.0.0/ServerManage-1.0.0.exe)
- **全部历史版本与更新说明**：[GitHub Releases](https://github.com/liuguoyu001/ServerManage/releases/latest)
- **SHA-256 校验值**：`C0D07F7CB2406EF16D8FA0619247907C4295BF719AAFF682213144B3D4B30BE8`

> 首次下载运行若出现 Windows SmartScreen 提示（因开源项目未购买商业代码签名证书），点击 **更多信息 → 仍要运行** 即可。

## 核心特性

- **SSH / SFTP 文件管理**：
  - 支持密码与 RSA / ECDSA / Ed25519（含 OpenSSH 格式及私钥口令）认证。
  - 首次连接核验 SHA-256 主机指纹，指纹异常变更自动阻断。
  - 异步目录浏览与缓存、流式分块上传队列（支持冲突覆盖/重命名/跳过与取消）、文件下载及单文件安全删除（禁止直接删除目录）。
- **交互式 SSH 终端 & 实时系统监控**：
  - 独立 PTY 交互式命令行（支持 ANSI 清洗、`Ctrl+C` 中断与上下键历史命令）。
  - 终端顶部四宫格实时看板：**CPU 占用（含核心数与 1/5/15 分钟平均负载）**、**网络带宽（主网卡识别、Mbps/Kbps 与 KB/s 双单位、双色实时波形图、峰值与累计流量）**、**内存与 Swap 占用**、**根目录磁盘空间**，通过独立只读 SSH `ChannelExec` 通道采样，不阻塞文件传输与终端输入。
- **个人升级知识库 & 本地 RAG AI 助手**：
  - 支持 Markdown 编写与 `.md` / `.doc` / `.docx` / `.txt` / `.pdf` 文档批量导入。
  - 支持只读扫描当前连接服务器的目录结构并自动生成带服务器标签的知识库条目。
  - 内置 30 家 OpenAI 兼容 / 原生 AI 模型预设与动态模型拉取，结合本地向量 + 中文关键词混合检索；同时支持通过本机 Chrome / Edge `--app` 独立应用窗口直接访问网页版 Gemini。
  - **严格安全边界**：AI 知识助手仅提供分析与可复制命令代码块，绝不自动在服务器执行任何命令。
- **双主题 & Wallpaper Engine 动态壁纸工坊**：
  - 内置 **深色现代渐变** 与 **浅色天蓝办公** 两套主题，窗口右下角一键切换并持久化保存。
  - 点击右下角 **`✦ 壁纸工坊`** 或按 **`Alt + Shift + T`** 打开工坊：自动发现本地 Steam Wallpaper Engine Workshop (`431960`) 壁纸（支持 `.mp4` 与 `scene.pkg` 内嵌视频/静图解包缓存）、支持导入本地视频/图片、自由调节遮罩暗度/面板玻璃浓度/背景模糊、静音与失焦省电暂停。

## 安全与本地隐私

- 服务器登录密码与私钥口令仅保存在当前会话内存中，不落盘、不写入日志。
- AI API Key 使用 **AES-256-GCM** 加密存储于 `%LOCALAPPDATA%\OpsKnowledgeSftp\secrets.vault`。
- 业务数据存储于 `%LOCALAPPDATA%\OpsKnowledgeSftp\data.db`（SQLite WAL 模式）。

## 技术栈

| 层级 | 技术选型 |
| --- | --- |
| 运行时 & GUI | Java 21, JavaFX 21.0.5 (`controls` / `graphics` / `media`) |
| SSH / SFTP | Apache MINA SSHD 2.14.0, Bouncy Castle 1.79, EdDSA 0.3.0 |
| 本地存储 & JSON | SQLite JDBC 3.47.1.0, Jackson 2.18.2 |
| 文档解析 | Apache POI 5.3.0, Apache PDFBox 3.0.3 |
| 日志 & 测试 | SLF4J 2.0.16, Logback 1.5.12, JUnit 5.11.4 |
| 打包发布 | Maven + JDK 21 `jpackage`（免 Java 自包含 Windows 镜像） |

## 本地构建与打包

### 前置条件
- **JDK 21**（需包含 `jpackage`，如 Eclipse Temurin JDK 21）
- **Maven 3.8+**

### 运行测试
```powershell
mvn test
```

### 开发模式运行
```powershell
mvn javafx:run
```

### 打包 Windows 免 Java 自包含应用 / 单文件安装包

1. **打包免安装版应用镜像**：
```powershell
powershell -ExecutionPolicy Bypass -File .\packaging\package-windows.ps1 -JdkHome "C:\path\to\jdk-21"
```
产物位于 `target\dist\OpsKnowledgeSftp\OpsKnowledgeSftp.exe`。

2. **打包单文件 Windows 安装包（需 WiX Toolset 3.14）**：
```powershell
powershell -ExecutionPolicy Bypass -File .\packaging\package-windows.ps1 -JdkHome "C:\path\to\jdk-21" -WixHome "C:\path\to\wix314" -Installer
```
产物位于 `target\installer\ServerManage-1.0.0.exe`。
