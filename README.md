# 五度圈转转乐（Circle of Fifths Twist）

一款安卓音乐学习小应用：拖动五度圈、松手吸附到最近的调位，点击色块即可播放对应的大小调和弦，支持三种乐器音色。

## 功能特性

- **旋转与吸附**：手指拖动五度圈，松手自动吸附到最近 30° 调位；快速甩动触发惯性滚动
- **和弦播放**：点击色块播放对应和弦——外圈为大调、内圈为相对小调，24 个调全覆盖
- **三音色切换**：钢琴 / 木吉他 / 电吉他
- **乐理标记**：两圈调名随盘旋转且文字始终正立；I/IV/V/vi/iii/vii/ii 七个级数标记固定显示
- **按下反馈**：按下色块变暗，松手弹起闪烁

## 技术栈

- 原生 Android（Kotlin），**纯 framework 实现，无 AndroidX 依赖**
- 自定义 View 绘制：两层 PNG（五度圈 + 固定框架）叠加，文字与级数由代码绘制
- SoundPool 播放 72 个预生成和弦 WAV
- AGP 9.3.0（内置 Kotlin），JDK 17，minSdk 24

## 构建

构建在 WSL 命令行完成（无需 Android Studio）：

```bash
source ~/Android/env.sh          # 设置 JAVA_HOME/ANDROID_HOME/PATH（~/.bashrc 通常已加载）
./gradlew assembleDebug
```

产物：`app/build/outputs/apk/debug/app-debug.apk`

部署到手机（小米 MIUI 推荐无线调试）：

```bash
adb pair <配对界面IP:端口> <配对码>   # 开发者选项 → 无线调试
adb connect <主界面IP:端口>
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

注意：配对端口用完即关，连接端口以无线调试主界面显示为准；锁屏或切换界面会刷新端口，需保持屏幕常亮。

## 音频资源与许可

72 个和弦 WAV 由单音采样离线拼接生成（起音对齐叠加 + 归一化），24 个和弦 × 3 音色：

| 音色 | 采样来源 | 许可 |
|------|----------|------|
| 钢琴 | ToneJS 内置（VSCO 2 CE） | CC-BY 3.0 |
| 木吉他 | FreePats FSS Steel-String | GPL + 例外条款 |
| 电吉他 | FreePats FSBS Clean | CC0 |

上架应用商店时请在 About 页面注明上述采样出处。

## 目录结构

```
app/src/main/
├── java/com/fifthspinfun/
│   ├── CircleOfFifthsView.kt    # 核心视图：旋转/吸附/手势/绘制/按下反馈
│   └── MainActivity.kt          # 音色按钮接线、声音播放
├── res/
│   ├── drawable-nodpi/          # circle_of_fifths.png、frame.png、图标
│   ├── drawable/                # 背景渐变、音色按钮 selector
│   ├── layout/activity_main.xml
│   ├── raw/                     # 72 个和弦 WAV（chord_<key>[_ag|_eg].wav）
│   └── values/
└── AndroidManifest.xml
```

## 维护提示

- `app/src/main/res/drawable-nodpi/` 两张主图按**图像中心对齐**叠加；色块边界在时钟 15+30k 度
- 按下反馈的视觉常量（`VISUAL_*_RATIO`、`PRESSED_ANGLE_INSET`）经过逐像素调校，修改前先看 `AGENTS.md`
- 源码素材原件在 `~/workDir/fifthPic/`（不要改动）
