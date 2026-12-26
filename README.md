# 制冷剂计算助手 (Android 原生版)

对标 **Chemours Refrigerant Expert™ 1.0** 的原生 Android 应用（Kotlin + Jetpack Compose + Material 3），集成开源高精度物性引擎 **CoolProp C++ (NDK/JNI)**，**100% 离线运行**。

## 内置功能
1. **循环计算（默认首页）**：单级压缩 / 带回热器单级 (IHX) / 双级复叠 (Cascade) / 单级热泵，支持冷量↔理论排量互斥锁定、混合冷媒温度滑移基准切换（平均/露点/泡点）、效率与压降设置、实时 `log p-h` 压焓图、状态点明细表、方案保存。
2. **管径选型**：吸气管 / 排气管 / 液管，基于 ACR Type L 铜管数据库与 Swamee-Jain Darcy-Weisbach 压降算法，支持垂直上升管回油流速校验与相邻规格对比。
3. **物性表**：单点 PT 速查 + 热力学/输运物性表（饱和/过热/过冷），支持 CSV 导出并分享到微信等应用。
4. **内置 14 种制冷剂**：`R-410A`、`R-134a`、`R-407C`、`R-32`、`R-22`、`R-404A`、`R-142b`、`R-245fa`、`R-515B`（按 ASHRAE 质量配比 `91.1% R-1234ze(E) + 8.9% R-227ea`）、`R-1233zd(E)`、`R-449A`、`R-513A`、`R-1234yf`、`R-454B`。

## 云端自动打包 APK（无需在电脑安装环境）
项目已内置 GitHub Actions 流水线：[`.github/workflows/build-apk.yml`](.github/workflows/build-apk.yml)。

1. 将本目录推送到任意 GitHub 仓库（`main` 分支）。
2. GitHub Actions 会自动：
   - 配置 JDK 17、Python 3.11、Android SDK 34、NDK 26.1、CMake 3.22
   - 拉取 CoolProp `v6.6.0` C++ 源码并静态编译进 `librefengine.so`
   - 构建 `arm64-v8a` Release 与 Debug APK
3. 在仓库 **Actions → Build Android APK** 运行完成后，直接下载 `RefrigerantExpert-arm64-release-apk` 压缩包，解压得到 `.apk` 传到安卓手机即可安装使用。
