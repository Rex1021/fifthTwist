# AGENTS.md

安卓五度圈应用（原生 Android，Kotlin，纯 framework 无 AndroidX）。两层 PNG 叠加：底层五度圈可拖动旋转（带惯性），顶层扇形框架固定，松手吸附到最近 30 度整数倍。点击色块播放对应和弦（三音色可切换）。

## 构建

- 构建环境在 WSL 内命令行完成（**无 Android Studio**）。`~/.bashrc` 已加载 `~/Android/env.sh`（JAVA_HOME/ANDROID_HOME/PATH）；新 shell 未加载时先 `source ~/Android/env.sh`
- 构建命令：`./gradlew assembleDebug` → 产物 `app/build/outputs/apk/debug/app-debug.apk`
- **JDK 17 必须**：AGP 9.3 构建用 `~/jdk/temurin-17.0.19`（env.sh 已设）。系统默认 JDK 25 不可用于构建
- SDK 在 `~/Android`（`local.properties` 已指向它）；SDK 组件仅 platform-36 / build-tools 36.0.0 / platform-tools
- Gradle 官方源下载经常中断，需要时用腾讯镜像：`https://mirrors.cloud.tencent.com/gradle/gradle-9.5.0-bin.zip`

## 技术栈要点（易错）

- **AGP 9.3.0 内置 Kotlin**：不要添加 `org.jetbrains.kotlin.android` 插件，不要在根 build.gradle.kts 声明 KGP。KGP 2.4.x 与 AGP 9.3 不兼容
- 无 AndroidX 依赖：只用 `android.app.Activity`、`android.view.View`、`android.animation.*`、`android.media.SoundPool`。不要引入 appcompat/material 库
- Manifest **无 `package` 属性**（namespace 在 `app/build.gradle.kts`）；包名 `com.fifthtwist`
- `local.properties` 是机器本地文件，勿提交

## 素材与交互约束

- `app/src/main/res/drawable-nodpi/`：`circle_of_fifths.png`（**无文字处理版**，原图环带文字已抹除并重建色块，调名由代码绘制）、`frame.png`（**已恢复用户原件**，含分隔线辐条）、`ic_launcher.png`。原件在 `~/workDir/fifthPic/`（勿动）
- 两张主图**设计为图像中心对齐**叠加：circle 色块边界在时钟 15+30k 度、中心 30k 度（0=12点=色块中心 C）；色块实际环带半径：内圈 0.205-0.315d、外圈 0.333-0.496d（d=直径，相对 1471px 素材）
- 交互规格：手指顺时针拖 → 圆盘顺时针转（`angleOf` 的 atan2 符号与 `canvas.rotate` 正向已相互验证）；rotationAngle 连续积累不 mod 360；吸附动画 280ms；改手势后需重验"手指 12 点→3 点应得 delta=+90°"
- **文字与级数标记**：两圈调名（外圈大调 `KEY_NAMES`、内圈小调 `RELATIVE_MINOR_NAMES`）位置随盘转、文字正立；7 个级数标记（`DEGREE_MARKERS`）固定在框架层不旋转——吸附后调位对齐固定位置、级数关系不变
- **按下反馈的几何常量是用户逐像素微调过的，勿随意改动**：`VISUAL_*_RATIO`（0.195/0.322 内圈、0.324/0.493 外圈）与 `PRESSED_ANGLE_INSET=0.0`。注意代码里有两套半径：点击判定带（`CHORD_*_RATIO`，决定播大调还是小调）与视觉反馈带（`VISUAL_*_RATIO`），不要混淆

## 音频资源（res/raw，72 个 WAV）

- 24 个和弦 × 3 音色：钢琴无后缀 `chord_c.wav`、木吉他 `chord_c_ag.wav`、电吉他 `chord_c_eg.wav`；键名 ASCII 化（F#→`fs`、Db→`db`），与 `KEY_NAMES`/`RELATIVE_MINOR_NAMES` 索引一一对应
- 来源与许可：钢琴=ToneJS（VSCO 2 CE，CC-BY 3.0）；木吉他=FreePats FSS Steel-String（GPL+例外，个人使用无碍）；电吉他=FreePats FSBS Clean（CC0）。上架商店需在 About 注明出处
- 音频由单音采样离线拼接生成（Python：读单音 WAV → 变速对齐音高 → 起音对齐叠加 → 归一化）。重新生成需重新下载采样包（GitHub 直连不通，用 `https://ghfast.top/` 前缀镜像）
- **历史教训**：此前电吉他和弦曾因拼接脚本漏掉变速（同一 region 内不同 midi 直接原样播放）导致音高全乱，已用 FSBS Clean small 版（`samples/bridge/small/`）重做并逐文件验证构成音 24/24 通过。拼接脚本在 `/tmp/opencode/eg_fix/gen_eg.py`（临时，未入库）。变调用 `ffmpeg -af "asetrate=44100*factor,aresample=44100"`，`factor=2^((midi-keycenter)/12)`
- 播放：SoundPool 三套 `majorSoundIds[3][12]`/`minorSoundIds[3][12]`；`setTimbre(0/1/2)` 切换；电吉他音量补偿 `EG_TIMBRE_VOLUME=0.85`
- tap 播放：短按 <250ms 且位移 <touchSlop；惯性甩动：松手速度 ≥150 度/秒触发（friction 0.965/帧、<30 度/秒转入吸附）

## UI 结构

- 浅色明亮风（暖米白径向渐变）；顶部标题「五度圈转转乐 / Circle of Fifths Twist」；底部两行级数图例 + 三个音色按钮（钢琴/木吉他/电吉他，`setTimbre` 接线在 MainActivity）+「拖动旋转 · 松手吸附」提示
- 音色按钮 selector 在 `drawable/btn_timbre_*.xml`（selected/pressed/normal 三态）

## 部署到手机（无线调试为主，usbipd 为备）

- **首选无线调试（已验证可靠）**：手机与 Windows 母机同 WiFi → 开发者选项 → 无线调试 → `adb pair <配对界面的IP:端口> <6位码>` 配对（配对码限时约1分钟）→ `adb connect <主界面IP:端口>`。注意：配对端口用完即关，连接端口以无线调试**主界面**显示为准，且每次服务重启端口会变
- 小米 MIUI 无线调试端口在锁屏/界面切换时会刷新；保持屏幕常亮、停留在无线调试界面再 connect，成功率最高
- **usbipd 桥接不可靠（小米 MIUI 已知问题）**：每次 usbip attach/detach 都触发手机 USB 模式重置回充电（usbipd-win issues #232/#323/#1097），大流量传输（adb install）必断连。除非 MIUI 稳定保持「传输文件(MTP)」模式（`2717:ff48`），否则不要走 USB 路线
- 若必须走 USB：手机开发者选项 → 默认 USB 配置 → 传输文件(MTP)；连接脚本 `~/Android/adb-connect.sh`（需 sudo）；PID 变化需重新 bind（UAC 提权，bat 脚本在 `C:\Users\LJ\AppData\Local\Temp\usbipd_bind.bat`）；usbip 客户端（`/mnt/c/Program Files/usbipd-win/wsl/usbip`）需写 `/var/run/vhci_hcd/`（已 chmod 777）和 sysfs `/sys/devices/platform/vhci_hcd.0/attach`（已 chmod 666）
- Windows 命令可从 WSL 经 `/mnt/c/...exe` 直接调用；`powershell.exe` 直调有 Vsock 报错时改用 `cmd.exe /c`
- 构建产物安装：`adb install -r app/build/outputs/apk/debug/app-debug.apk`

## 微信小程序版（weapp/，与 Android 并存）

- **结构**：原生小程序 + Canvas 2D，页面在 `weapp/pages/index/`，核心逻辑 `weapp/utils/circle.js`（纯 JS 可 node 单测），常量 `weapp/utils/config.js` **搬运自 `CircleOfFifthsView.kt` companion object，两侧必须保持同步，勿单边改**（几何/交互参数用户微调过）
- **资源生成脚本**（勿手改产物）：`bash tools/convert_audio.sh`（72 WAV→MP3，**48k**，控制主包 <2M 上传限制）与 `python3 tools/compress_images.py`（PNG 等比压缩到 768px）；产物在 `weapp/assets/`
- **包体积约束**：微信主包强制 ≤2M（超则上传失败），1.5M 为建议线、图片/音频资源>200K 为纯建议提示（均可忽略不影响上传）。当前主包约 1.6M。若需继续减小：降音频码率或把图片缩更小
- **小程序头像**：与安卓一致的图标已导出在 `tools/app_icon.png`（黑底方形 512px，勿放入 weapp/assets/ 以免计入代码包），上传于微信公众平台「设置→基本设置→小程序头像」
- **单测**：`node weapp/test/circle.test.js`（覆盖角度换算/±180 修正/命中/吸附/惯性/tap）
- **预览流程**：微信开发者工具导入 `weapp/` 目录；`project.config.json` 的 `appid` 需替换为正式 AppID（默认 `touristappid` 游客模式）。**无法命令行构建**
- **与安卓版差异**：播放用 `wx.createInnerAudioContext()`（延迟高于 SoundPool 约 200–500ms，未用 WebAudio 低延迟方案）；手势简化为单指（未移植多指切换）；音频文件为 MP3（安卓为 WAV），图片为压缩版
- 上架/审核需在 About 注明采样出处（同安卓版：ToneJS CC-BY、FreePats GPL/CC0）

## 其他

- 目录是 git 仓库（有提交历史，HEAD 在 `master`），项目目录名 `fifthTwist`
- 应用名「五度圈转转乐」（strings.xml app_name，桌面与 App 内标题一致）
- 用户不信任 @designer 的产出（多次返工），涉及本项目的视觉/交互修改优先由 orchestrator 或 @fixer 直接处理，并以数值验证（PIL 像素分析等）佐证
