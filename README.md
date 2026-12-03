# YC_MCSync

在游戏中将一台电脑的 Minecraft 客户端环境（包括模组、光影、设置等）快速迁移到另一台电脑。

[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.11-brightgreen)]()
[![Loader](https://img.shields.io/badge/Loader-Fabric-blue)]()
[![License](https://img.shields.io/badge/License-MIT-yellow)]()

![主页面](docs/screenshots/main-screen.jpg)

![导出界面](docs/screenshots/export-screen.jpg)

## 安装

1. 装 Minecraft 1.21.11，Fabric Loader 0.18.1 或更高。
2. 把 yc-mcsync-0.6.2-mc1.21.11.jar 放入游戏目录的 mods/ 文件夹中。
3. 进游戏，在主页面右上角点击 **YC_MCSync**即可开始使用。

导出：点击导出，确认即将导出的配置清单，复制"迁移码"
导入：点击导入，输入"迁移码"，确认即将新增与覆盖的文件，确认导入，重启游戏后生效。

**24小时有效，最多可使用 10 次。**

## 传输内容

传：`mods/（模组文件夹）`、`resourcepacks/（资源包文件夹）`、`shaderpacks/（光影包文件夹）`、`config/（大部分模组设置）`、`options.txt（游戏基础设置）`、`servers.dat（服务器列表）`，如果有额外需求需导出，可以对文件夹进行勾选，一并导出。

本模组**不传输**`saves/`（单人存档）和启动器账号。

不支持导出超过 **200 MB** 的单个文件。导入时会核对 Minecraft 版本和加载器，同个 Mod ID 有两个版本会先清理旧版本。导入前模组会备份旧环境，模组仅保留最近**5次**的备份，如需还原可立即选择备份进行还原。

## 文件传输方式
服务器内置了作者的服务器进行文件的中转与传输，这需要一定的维护成本，但**模组所有功能完全免费**，为了防止滥用，作者限制一定量的使用额度（**如果是正常使用，这完全足够！**）

公开的模组、资源包、光影，导出时**不会消耗使用额度**，将会按哈希去 Modrinth 进行查询，导入时直接从 Modrinth 拉取，国内优先走 MCIM 镜像源加速，失败时自动回退官方 CDN”
只有没收录的私有文件和配置文件才走中转服务器，消耗使用额度。

如果你有自己的服务器，且额度不够用于自己的游戏环境迁移，可参考以下内容。

## 服务端

仓库里有两份源码：`mc-sync-mod/` 是客户端模组，`mc-sync-server/` 是中转服务端，都要 Java 21。

编译服务端：

```bash
cd mc-sync-server
gradle bootJar
```

改 `application.properties`：

```properties
server.port=8080
mcsync.storage-dir=./mc-sync-data
mcsync.ttl-hours=24
mcsync.max-downloads=10

mcsync.quota.upload-6h-mb=100
mcsync.quota.upload-24h-mb=300
mcsync.quota.download-6h-mb=200
mcsync.quota.download-24h-mb=500

# 必须和客户端 ModConfig.SIGNING_SECRET 一致
mcsync.hmac-secret=YOUR_CUSTOM_SECRET_KEY
```

启动：

```bash
java -Xmx512m -jar mc-sync-server-0.6.0.jar
```

要让客户端连自己的服务端，改 `mc-sync-mod/src/main/java/com/mcsync/config/ModConfig.java` 里的 `SERVER_URL` 和 `SIGNING_SECRET`，然后：

```bash
cd mc-sync-mod
gradle build
```

产物在 `mc-sync-mod/build/libs/`。

## 开源协议

[MIT License](LICENSE)
