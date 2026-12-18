# CMHR-Box

基于 [v2rayNG](https://github.com/2dust/v2rayNG)（Xray 内核）的 Android 代理客户端，界面使用 [telegram-11-ui](https://github.com/cmhr0086/telegram-11-ui)（tgui）。
包名 `com.cmhr.box`，与 1.x（CCHR-Box，`com.cchr.box`）并存，不做覆盖升级。

## 2.1.0 正式版

本版使用 [v2rayNG 2.4.6](https://github.com/2dust/v2rayNG/tree/2.4.6) 和 [AndroidLibXrayLite v26.12.11](https://github.com/2dust/AndroidLibXrayLite/releases/tag/v26.12.11)。GitHub Release 仅发布源码，不提供 APK 或 AAB。构建时请通过 Git 检出子模块。

```bash
git clone --branch v2.1.0 https://github.com/cmhr0086/cmhr-box.git
cd cmhr-box
git submodule update --init
```

首页的「已用流量」卡片位于公告上方，点击可进入订阅管理。未激活或缺少数据时显示 `--`，达到总量的 90% 时标红。侧边栏「代理行为」集中提供路由模式、分应用代理和三个内置 Geo 文件的更新功能。

首次使用时按设备上最早的有效 Geo 文件时间计时。距上次完整更新满 72 小时后，回到首页时会在公告等弹窗结束后提醒更新。点击「立即更新」会打开 Geo 页面并开始下载。每次显示后至少间隔 24 小时才会再次提醒。三个文件全部更新成功才重置计时，切换来源或部分失败不会延后到期时间。

激活和刷新时可附带安装编号、机型、Android 版本和应用版本。随机编号保存在应用的非备份目录，换网络不改变编号，重装或清除数据会生成新编号。旧版请求仍受支持。

## 结构

```
upstream/v2rayNG/         子模块，锁定上游 tag，不直接修改
upstream/telegram-11-ui/  子模块，tgui 界面库
patches/                  对 v2rayNG 的补丁（应用到 .patched/ 副本）
scripts/                  apply-patches.sh、build-native.sh、check-boundaries.sh
buildSrc/                 接口地址配置（EndpointConfiguration）
engine-api/               代理引擎接口，不依赖任何上游
engine-v2rayng/           适配器，唯一允许 import com.v2ray.ang.* 的模块
cmhr-core/                邀请码、订阅、用量、公告、应用控制
app/                      壳：Application、tgui 页面、依赖注入
```

依赖方向：`app → cmhr-core → engine-api`，`engine-v2rayng → engine-api, :v2rayng`。
`app` 只在 `AppGraph` 里引用 `engine-v2rayng`；`app`、`cmhr-core` 不得 import `com.v2ray.ang.*`（`scripts/check-boundaries.sh` 检查）。

## 构建

需要 JDK 21、Android SDK（platform 36 和 37.1、build-tools 37）、NDK `30.0.16248370`（编译 hev）和 `28.2.13676358`（tgui 的 rlottie）、CMake 3.22.1。

```bash
git submodule update --init
scripts/build-native.sh      # 下载与子模块 gitlink 对应的 libv2ray.aar，编译 hev-socks5-tunnel 到 native/
scripts/apply-patches.sh     # 复制 V2rayNG/app 到 .patched/ 并按编号打补丁，复制原生库
./gradlew :app:assembleDebug
```

`local.properties` 至少需要 `sdk.dir=...`。

### Windows / PowerShell

用 Android Studio 打开包含 `settings.gradle.kts` 的 CMHR-Box 目录。Gradle JDK 选择 JDK 21，使用仓库自带的 Wrapper。命令行需要 Git、JDK 21（设置 `JAVA_HOME`）、Windows 自带的 tar、curl 和 Android SDK Command-line Tools。脚本默认使用 `D:\Android\Sdk` 与 `D:\Android\Gradle`，可用 `-Sdk`、`-GradleHome` 指定其他目录。

首次从 Git 检出后，在项目根目录执行以下命令。Setup 会安装 SDK 36、37.1、Build Tools、CMake 和两套 NDK，并更新本机的 sdk.dir。

```powershell
git submodule update --init
git -C upstream/v2rayNG submodule update --init --recursive hev-socks5-tunnel
.\scripts\build.ps1 Setup
.\scripts\build-native.ps1
.\scripts\build.ps1 Prepare
```

已有匹配的 `native/libs` 时可跳过 HEV 编译。Prepare 从 v2rayNG 当前提交导出源码，应用补丁并复制原生库，旧副本会保留在 `.patched/previous-*`。升级上游、重编原生库或改补丁后再运行 Prepare。不要在 Gradle 构建期间替换副本。首次下载当前锁定的 Xray AAR 时会核对 SHA-256。升级到其他内核版本时请先按上文运行 `scripts/build-native.sh --aar-only` 获取匹配的 AAR。

日常构建只需按需运行其中一条命令。依赖已缓存时可追加 `-Offline`。

```powershell
.\scripts\build.ps1 Debug
.\scripts\build.ps1 Test
.\scripts\build.ps1 Release
.\scripts\build.ps1 All
```

Release 和 All 需要在本机 `local.properties` 配置 `CMHR_SIGNING_STORE_FILE`、`CMHR_SIGNING_STORE_PASSWORD`、`CMHR_SIGNING_KEY_ALIAS`、`CMHR_SIGNING_KEY_PASSWORD`。密钥相对路径以 app 目录为基准。不要提交或分享密钥和本地配置。APK 输出至 `app/build/outputs/apk/`，正式版构建脚本会执行 apksigner 验签。

## 服务地址

仓库不包含部署方的业务地址。未配置时，订阅、公告和应用控制等对应服务关闭，Geo 更新仍可使用公开来源。自行部署时可按需配置以下选项。

| 键 | 作用 |
|---|---|
| `CMHR_SUBSCRIPTION_ENDPOINT` | `POST {inviteCode, versionCode, device?}` → `{subscriptionUrl}`，失败时非 2xx + `{message}` |
| `CMHR_ANNOUNCEMENT_ENDPOINT` | `GET` → `{enabled, title, content, updatedAt}` |
| `CMHR_APP_CONTROL_ENDPOINT` | `GET` → `{serviceEnabled, minVersionCode, updateUrl, updateMessage, disabledMessage}` |
| `CMHR_DEFAULT_UPDATE_URL` | 应用控制没有给出有效 https 更新链接时使用的备用链接 |
| `CMHR_GEO_MIRROR` | 可选 Geo 镜像站根地址。只配置在构建环境中，客户端无需站点密码 |

配置镜像后，客户端优先直连 `/geo/{source}/{file}`，校验响应头 `X-Checksum-Sha256` 和文件结构。来源标识为 `loyalsoldier`、`runetfreedom`、`fdeghy`，精简 IP 文件固定使用 `common`。未配置镜像或校验、下载失败时，依次尝试 GitHub 和 jsDelivr。每个文件使用临时文件校验后再替换，失败时保留该文件的本地版本。APK 仍包含初始 Geo 文件。

读取顺序：Gradle `-P` → 同名环境变量 → `local.properties`（已被 Git 忽略）→ 空。非空值必须是不带用户凭据和片段的 https 地址；任一为空只停用对应功能。

## 升级 v2rayNG

1. `git -C upstream/v2rayNG fetch --tags && git -C upstream/v2rayNG checkout <新 tag>`
2. 对照新 tag 的 `V2rayNG/gradle.properties` 更新根目录 `gradle.properties` 中复制过来的那一段。
3. `scripts/build-native.sh && scripts/apply-patches.sh`，补丁打不上时脚本会直接失败（不允许模糊匹配）。
4. `./gradlew :v2rayng:testPlaystoreDebugUnitTest :cmhr-core:testDebugUnitTest :engine-v2rayng:testDebugUnitTest :app:assembleDebug`
5. 提交子模块指针。

## 许可证

本项目以 GPL-3.0 发布，见 [LICENSE](LICENSE)。
v2rayNG 为 GPL-3.0；telegram-11-ui 源自 Telegram for Android，为 GPL-2.0 或更高版本。各上游的版权与许可声明保留在各自子模块中。
