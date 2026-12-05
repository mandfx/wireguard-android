# WireGuard for Android · HyperOS 风格定制版

基于 [WireGuard 官方 Android 客户端](https://www.wireguard.com/) 的 UI 重制版本。采用 **Material 3 主题层定制**（不引入任何第三方 UI 库），实现 HyperOS / MIUI 风格的视觉与交互；底层 VPN 能力（内核实现优先、Go 用户态回退）保持不变。

## 设计图

<table>
  <tr>
    <td align="center"><b>亮色主题</b><br><img src="docs/design/home_light.svg" width="300" alt="主页亮色主题设计图"></td>
    <td align="center"><b>深色主题</b><br><img src="docs/design/home_dark.svg" width="300" alt="主页深色主题设计图"></td>
  </tr>
</table>

> 设计图源文件：[亮色](docs/design/home_light.svg) · [深色](docs/design/home_dark.svg)

## 主要改动

### 主页
- **状态英雄卡**：连接态蓝色渐变卡片 + 勾形盾牌，未连接灰色卡片 + 减号盾牌，右下角裁切装饰
- **统计双卡**：下行 / 上行实时流量，每秒刷新
- **隧道区段**：卡片式隧道列表（名称、地址、流量、HyperOS 胶囊开关），空隧道时显示引导态
- 新建隧道 FAB，位置与设计图一致

### 设置页
- 卡片式分组、MIUI 蓝配色（亮 `#3478F6` / 暗 `#5E9AFF`）
- 移除卡片间分隔线，高级选项平铺
- 添加快捷磁贴项保留，点击有引导提示
- 暗色主题开关全版本可用

### 通用
- **沉浸式状态栏 / 导航栏**（`enableEdgeToEdge`），标题居中、返回居左、菜单居右
- **扫码页**：自定义 Activity，返回键可用、提示文字清晰
- **HyperOS 胶囊开关**：Canvas 自绘，轨道 54×30dp、旋钮 22dp，主页 / 详情页 / 设置页三处统一
- R8 代码混淆 + 资源收缩（release 包约 6.3 MB）

## 构建

### 环境要求
- JDK 21、Android SDK（API 36 / NDK 28.2.13676358 / CMake 3.22.1）
- Go 工具链由 Makefile 自动下载（1.24.3），无需预装
- 拉取 submodule：`git clone --recurse-submodules <repo>`

### 本地编译
```bash
export JAVA_HOME=/path/to/jdk-21
export GOPROXY=https://proxy.golang.org,direct   # 境内可换 https://goproxy.cn,direct
./gradlew assembleRelease
```
产物：`ui/build/outputs/apk/release/ui-release-unsigned.apk`（未签名）。

### GitHub Actions
仓库已配置 [完整编译流水线](.github/workflows/build.yml)：含 submodule 拉取、**libwg-go.so 现场编译**（Go → CGO 交叉编译）、三个 so 完整性校验、自动签名与产物上传。推送 `v*` 标签会自动发 GitHub Release。

> `libwg-go.so` 是 WireGuard 的 Go 用户态核心库。流水线会删除本地预置的二进制 workaround，强制由 CMake 现场编译，避免缺库。

## 已知限制
- 当前 `abiFilters` 仅保留 `arm64-v8a`；如需全 ABI，移除 `tunnel/build.gradle.kts` 与 `ui/build.gradle.kts` 中的 `abiFilters` 限制
- CI 使用临时 keystore 签名；正式发布请改用自有签名密钥（GitHub Secrets）
- 部分 EMUI 机型的导航栏深色背景为系统级行为，应用层无法覆盖

## 上游项目
- Play 商店：[com.wireguard.android](https://play.google.com/store/apps/details?id=com.wireguard.android)
- 隧道库（Maven Central）：`com.wireguard.android:tunnel`
- 翻译：[Crowdin](https://crowdin.com/project/WireGuard)
- 许可证：Apache 2.0
