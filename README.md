# YC_MCSync

**Pure In-Game Minecraft Client Environment Migration Mod (Fabric)**  
纯游戏内一键迁移客户端环境（模组、材质包、光影、按键与配置）的轻量级 Fabric 模组。

[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.11-brightgreen)]()
[![Loader](https://img.shields.io/badge/Loader-Fabric-blue)]()
[![License](https://img.shields.io/badge/License-MIT-yellow)]()

---

## ✨ 为什么做 YC_MCSync？

换电脑、去网吧、重装整合包时，重新配一遍客户端总是很麻烦：不仅要搬运几十个模组、资源包和光影，还要重新调 `options.txt` 按键绑定、视频设置、服务器收藏列表和各种模组配置。

**YC_MCSync** 的定位非常明确：**A 机到 B 机的一次性客户端环境迁移**。
- **游戏内完成全部操作**：无需安装额外桌面端软件、无需注册登录、无需内网穿透或端口映射。
- **8 位一次性迁移码**：A 机一键生成 `XXXX-XXXX` 迁移码（默认 24 小时有效），B 机输入即可预览差异并增量同步。
- **智能直链分流 + 国内镜像加速**：导出时自动通过 SHA-1 查询 Modrinth 公开资源。已收录的模组、资源包、光影**不经过中转服务器**；导入时优先从 **MCIM 国内镜像** 拉取，失败自动回落至 Modrinth 官方 CDN。
- **安全与隐私边界**：仅同步客户端环境（`mods/`、`resourcepacks/`、`shaderpacks/`、`config/`、`options.txt`、`servers.dat` 及常见模组配置目录），**自动排除 `saves/` 存档与启动器账号凭证**。

---

## 🚀 核心特性

- **四栏可视化清单**：导出与导入界面均按「模组 / 资源包 / 光影 / 配置与附加目录」分栏展示，支持自定义额外目录勾选与中文悬浮说明。
- **差异增量 + 秒传去重**：本地已存在且 SHA-256 相同的模组自动跳过；中转服务器已缓存的文件块直接秒传。
- **无缝配置生效与防误删还原**：
  - 通过 `PreLaunch` 钩子在游戏加载前写入 `options.txt` 与 `servers.dat`，完整保留第三方模组按键绑定。
  - 导入前自动备份最近 **5 次** 旧环境，支持在游戏内一键「还原配置」回滚覆盖与新增文件。
  - 被 Windows 占用的 `.jar` 文件会在退出游戏后由独立 Java 后台进程自动完成替换，无黑框弹窗。
- **严格的版本校验与模组去重**：导入前强制核对 Minecraft 版本与加载器类型；自动清理同 Mod ID 但文件名不同的旧版本冲突模组。

---

## 📦 玩家使用指南（Releases 成品版）

1. 前往本仓库右侧 **[Releases](../../releases)** 页面，下载对应 Minecraft 版本的 `yc-mcsync-x.x.x-mc1.21.11.jar`（需配合 Fabric API）。
2. 将 `.jar` 放入客户端 `.minecraft/mods/` 文件夹并启动游戏。
3. 在游戏主菜单点击 **YC_MCSync** 按钮进入主界面：
   - **导出端**：点击「将当前配置导出」→ 确认清单后点击「导出并生成迁移码」→ 复制 8 位迁移码。
   - **导入端**：点击「使用迁移码导入」→ 输入 8 位迁移码预览差异 → 点击「确认导入」→ 完成后重启游戏即可。

> **关于内置公共中转服务**  
> Releases 成品版内置了由作者个人维护的公共演示中转服务器（用于小体积配置文件与未收录的私有资源），并设有 **6 小时 / 24 小时分段额度限制**（主页可实时查看剩余用量）。Modrinth 公开资源走直链下载，**不消耗任何中转额度**。如需无限额度或团队长期使用，请按下方教程自行部署服务端。

---

## 🛠️ 服务端自部署与源码编译

仓库包含两部分源码：
- `mc-sync-mod/`：Fabric 客户端模组（Java 21）
- `mc-sync-server/`：轻量级 Spring Boot 3.4 中转服务端（Java 21）

### 1. 部署中转服务端 (`mc-sync-server`)

你可以直接下载 Releases 中的服务端压缩包，或自行编译：

```bash
cd mc-sync-server
gradle bootJar
```

修改同目录下的 `application.properties`：

```properties
server.port=8080
mcsync.storage-dir=./mc-sync-data
mcsync.ttl-hours=24
mcsync.max-downloads=10

# 中转限额设置（MB）
mcsync.quota.upload-6h-mb=100
mcsync.quota.upload-24h-mb=300
mcsync.quota.download-6h-mb=200
mcsync.quota.download-24h-mb=500

# 请求签名密钥（必须与客户端 ModConfig.SIGNING_SECRET 一致）
mcsync.hmac-secret=YOUR_CUSTOM_SECRET_KEY
```

启动服务端：

```bash
java -Xmx512m -jar mc-sync-server-0.6.0.jar
```

### 2. 编译自定义客户端 (`mc-sync-mod`)

编辑 `mc-sync-mod/src/main/java/com/mcsync/config/ModConfig.java`：
- 将 `SERVER_URL` 改为你的服务端地址（例如 `http://your-domain.com:8080`）。
- 将 `SIGNING_SECRET` 改为与服务端 `mcsync.hmac-secret` 一致的密钥。

然后运行编译：

```bash
cd mc-sync-mod
gradle build
```

编译产物位于 `mc-sync-mod/build/libs/`。

---

## 📄 开源协议

本项目基于 [MIT License](LICENSE) 开源。
