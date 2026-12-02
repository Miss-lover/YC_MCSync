# MC Sync - Phase 1 (Minecraft 1.21.11 Fabric)

第一阶段目标：**纯本地验证**（不依赖云端），在同一台电脑上完成环境打包导出、SHA-256 校验、版本匹配检查与本地导入。

## 你需要先准备什么（Windows 电脑）

1. **JDK 21**（Minecraft 1.21.11 要求 Java 21）
2. **Gradle**（推荐用 IntelliJ IDEA 直接打开本项目，或安装 Gradle 后双击 `build.bat`）

## 如何构建出 `.jar` 文件

1. 解压本压缩包到任意目录（路径尽量不要包含中文或空格）。
2. 双击运行 **`build.bat`**（或在终端运行 `gradle build`）。
3. 首次运行会自动下载 Minecraft 1.21.11 和 Fabric 依赖（需要联网，约 2–5 分钟）。
4. 构建完成后，在 `build/libs/` 目录下找到 **`mc-sync-0.1.0.jar`**。

## 如何测试第一阶段功能

1. 将 `mc-sync-0.1.0.jar` 和对应版本的 **Fabric API (`0.141.6+1.21.11`)** 放入你的 Minecraft 1.21.11 (Fabric Loader `>=0.18.1`) 的 `mods/` 文件夹。
2. 启动游戏，在主菜单右上角点击 **`MC Sync`** 按钮。
3. 点击 **导出当前环境到本地 ZIP**，会在游戏目录 `mc-sync/exports/` 下生成迁移包与 `.sha256` 校验文件。
4. 点击 **从本地 ZIP 导入环境**，选择刚才导出的包即可验证版本检查、自动备份（`mc-sync/backups/`）和 Windows 文件锁安全替换。
