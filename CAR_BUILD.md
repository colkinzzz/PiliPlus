# PiliPlus 极氪 SA8295 车机适配版（2.2.1）

基于上游 [`bggRGjQaUbCoE/PiliPlus`](https://github.com/bggRGjQaUbCoE/PiliPlus) `2.2.1` 重新移植并针对 **极氪 SA8295（Android 12 / API 32，`2560×1600 @ 160dpi`，右侧分屏 `1696×1600, x=864`）** 深度优化。

## 核心车机特性

1. **原版经典详情页双栏布局**：
   - **左侧主列**：上方 16:9 播放器，下方展示视频简介，简介正下方在同一滑动区域紧跟评论区；
   - **右侧边栏**：独立滚动的「相关视频（推荐视频）」与「播放列表」。
2. **标准车载影视音频通路（无常驻媒体图标）**：
   - 行为对齐车机版爱奇艺等影视软件，不在车机媒体中心常驻音乐源图标；
   - `mpv` 默认优先 `audiotrack,aaudio,opensles`，申请 `USAGE_MEDIA + CONTENT_TYPE_MOVIE` 的标准 `AUDIOFOCUS_GAIN`，打开视频自动暂停车机音乐，切去音乐 App 播放时视频自动暂停且不反抢通道；
   - 默认开启双声道立体声安全下混（`--audio-channels=stereo`），防止杜比/5.1 多声道片源无声；
   - 设置 → 播放设置提供「车机导航播报压低音量」开关（关闭适配头枕独立播报，开启适配全车混音压音至 35%）。
3. **极氪 5G 以太网识别与弱网恢复**：
   - `ConnectivityResult.ethernet` 与 `wifi` 同等视为高速免流网络，点播/直播默认高画质起播，切网/过隧道自动重建连接池并带 1/2/4/8s 退避重连与 15s 卡死看门狗。
4. **2.5K `160dpi` 大屏触控与分屏实时同步**：
   - 车机版默认启用横屏、`uiScale = 1.15`、推荐卡片默认宽度 `260`、播放器控键热区 `≥ 48dp`、加粗进度条；
   - 原生 `car_window` 通道实时推送全屏 ↔ 分屏窗口状态；`CarViewport` 与 `CarSideNavigation` 修复侧栏与键盘避让；`showMenu` 弹窗采用 `Overlay` 局部坐标；登录页默认进入放大版（`256×256`）扫码登录。
5. **大屏性能与构建门禁**：
   - 缩略图解码 `memCacheWidth` 归档至固定档位桶（`120/240/360/480/640/960/1280`），全屏 ↔ 分屏切换复用纹理不重复软解；Flutter 图片缓存上限提升至 `180MB`；关闭车机无效重力传感器监听；
   - `arm64-v8a` 专用包（`com.example.piliplus.car` / `PiliPlus Car`）强制 `ZIP_STORED`（DEX `039` + `.so` 零压缩）+ `zipalign -P 16 4` + `v1/v2/v3` 全签名校验。

## 模拟器仿真命令（API 32）

- 模拟全屏：`adb shell wm size 2560x1600` + `adb shell wm density 160`
- 模拟右侧分屏宽：`adb shell wm size 1696x1600` + `adb shell wm density 160`

## GitHub Actions 签名配置（可选）

如需与既有车机安装包（例如 `PiliPlus-ZeeLoad-r2`）保持同一证书实现免卸载覆盖升级，可在仓库 Settings → Secrets 中配置：
- `CAR_KEYSTORE_BASE64`、`CAR_STORE_PASSWORD`、`CAR_KEY_ALIAS`、`CAR_KEY_PASSWORD`
