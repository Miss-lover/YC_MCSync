@echo off
chcp 65001 >nul
echo === MC Sync (1.21.11 Fabric) Windows 一键构建脚本 ===
echo.

where java >nul 2>nul
if %errorlevel% neq 0 (
    echo [错误] 未检测到 Java。请先安装 JDK 21（例如 Eclipse Temurin 21）。
    pause
    exit /b 1
)

where gradle >nul 2>nul
if %errorlevel% neq 0 (
    echo [提示] 未检测到系统 Gradle。
    echo 你可以用以下两种方式之一构建：
    echo   1. 用 IntelliJ IDEA 打开本文件夹，IDEA 会自动下载 Gradle 并构建；
    echo   2. 在 PowerShell 运行: winget install Gradle.Gradle
    echo      安装后重新双击本脚本即可。
    pause
    exit /b 1
)

echo [1/2] 正在拉取 Minecraft 1.21.11 与 Fabric 依赖并编译（首次可能需要几分钟）...
call gradle build
if %errorlevel% neq 0 (
    echo [错误] 构建失败，请检查上方报错或网络连接。
    pause
    exit /b 1
)

echo.
echo [2/2] 构建成功！
echo 请在 build\libs\ 目录找到 mc-sync-0.1.0.jar（不要选 -sources.jar），
echo 将它放入你的 Minecraft 1.21.11 (Fabric) 客户端 mods 文件夹即可测试。
pause
