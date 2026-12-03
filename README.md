# YC_MCSync

把一台电脑的 Minecraft 客户端环境搬到另一台电脑，不用手动打包、不用传整个整合包。

装上模组，进游戏点导出，拿到一个 8 位码；另一台电脑进游戏点导入，输码就行。模组、资源包、光影、按键和配置都会过来，单人存档和账号不会传。

[![Minecraft](https://img.shields.io/badge/Minecraft-1.21.11-brightgreen)]()
[![Loader](https://img.shields.io/badge/Loader-Fabric-blue)]()
[![License](https://img.shields.io/badge/License-MIT-yellow)]()

## 需要什么

- Minecraft Java 1.21.11
- Fabric Loader >= 0.18.1，Fabric API
- Java 21

## 怎么用

1. 去 [Releases](../../releases) 下载 `yc-mcsync-0.6.2-mc1.21.11.jar`，放进 `.minecraft/mods/`，启动游戏。
2. 主菜单点 **YC_MCSync**。
3. 要搬走的那台电脑：点导出，确认清单，点导出，复制 8 位迁移码。
4. 要搬到的那台电脑：点导入，输码，先看一眼差异清单，确认导入，重启游戏。

迁移码 24 小时有效，最多用 10 次。导入前会自动备份旧环境，最近 5 次都能在游戏里一键还原。

## 传什么，不传什么

传：`mods/`、`resourcepacks/`、`shaderpacks/`、`config/`、`options.txt`、`servers.dat`，还有你在导出页勾选的额外目录。

不传：`saves/` 单人存档，启动器账号凭证。

单个文件超过 200 MB 导不出去。导入会先核对 Minecraft 版本和加载器，同个 Mod ID 有两个版本时会自动清理旧的，免得进游戏闪退。

## 文件怎么走

能公开查到的模组、资源包、光影，导出时按哈希去 Modrinth 查，导入时直接从 Modrinth 拉，国内先走 MCIM 镜像，拉不到再回官方 CDN。这些文件不走中转，也不占中转额度。

只有没收录的私有文件和小配置文件才走中转。成品版里带了一个作者自己维护的演示中转，主页能看到 6 小时和 24 小时各用了多少，断网了会直接提示不能用。用得多、长期用，自己搭一个服务端，见下面。

## 自己搭服务端

仓库里有两份源码：`mc-sync-mod/` 是客户端模组，`mc-sync-server/` 是中转服务端，都是 Java 21。

编译服务端：

```bash
cd mc-sync-server
gradle bootJar
```

改 `application.properties`，主要是端口、存放目录、有效期和额度：

```properties
server.port=8080
mcsync.storage-dir=./mc-sync-data
mcsync.ttl-hours=24
mcsync.max-downloads=10

# 中转限额（MB）
mcsync.quota.upload-6h-mb=100
mcsync.quota.upload-24h-mb=300
mcsync.quota.download-6h-mb=200
mcsync.quota.download-24h-mb=500

# 请求签名密钥，必须和客户端 ModConfig.SIGNING_SECRET 一致
mcsync.hmac-secret=YOUR_CUSTOM_SECRET_KEY
```

启动：

```bash
java -Xmx512m -jar mc-sync-server-0.6.0.jar
```

再编译一个指向自己服务端的客户端：改 `mc-sync-mod/src/main/java/com/mcsync/config/ModConfig.java` 里的 `SERVER_URL` 和 `SIGNING_SECRET`，然后：

```bash
cd mc-sync-mod
gradle build
```

产物在 `mc-sync-mod/build/libs/`。

## 开源协议

[MIT License](LICENSE)
