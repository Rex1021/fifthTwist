// 常量配置：全量搬运自 Android 版 CircleOfFifthsView.kt companion object。
// 几何比值与交互参数与安卓版严格一致（用户逐像素微调过，勿随意改动）。
// 供 weapp 页面与 node 单测共同使用。

// ============ 交互参数 ============
const SNAP_ANIM_DURATION = 280        // 吸附动画时长（毫秒）
const PRESSED_DOWN_DURATION_MS = 60   // 扇区按下反馈：淡入时长（毫秒）
const PRESSED_UP_DURATION_MS = 120    // 扇区按下反馈：抬起淡出时长（毫秒）
const PRESSED_CANCEL_DURATION_MS = 80 // 扇区按下反馈：拖动取消淡出时长（毫秒）
const PRESSED_MAX_ALPHA = 0.30        // 按下反馈最大叠加透明度（0..1）
const PRESSED_ANGLE_INSET = 0.0       // 扇区反馈两侧角度内缩量（度），勿改
const FLASH_MAX_ALPHA = 0.30          // 松手闪烁最大透明度（0..1）
const FLASH_DURATION_MS = 180         // 松手闪烁时长（毫秒）
const FLING_SAMPLE_COUNT = 3          // 角速度采样样本数（松手用最近两个估算）
const FLING_FRICTION = 0.965          // 惯性每帧摩擦系数（60fps 基准，指数换算帧率无关）
const FLING_MIN_VELOCITY = 150        // 触发惯性甩动的最小松手角速度（度/秒）
const FLING_STOP_VELOCITY = 30        // 惯性停止阈值（度/秒），低于则转入吸附
const VELOCITY_SAMPLE_MAX_GAP_MS = 120 // 距最后移动样本超过此毫秒数视为停顿（速度按 0）
const TAP_MAX_DURATION_MS = 250       // tap 判定最大按下时长（毫秒）
const TOUCH_SLOP = 8                  // 拖动判定阈值（逻辑像素，对应安卓 8dp touchSlop）

// ============ 音色 ============
const TIMBRE_COUNT = 3
const EG_TIMBRE_INDEX = 2
const EG_TIMBRE_VOLUME = 0.85         // 电吉他音量补偿
const TIMBRE_SUFFIXES = ['', '_ag', '_eg'] // 钢琴/木吉他/电吉他 文件名后缀

// ============ 点击判定带半径比（决定播大调还是小调）============
const CHORD_MINOR_INNER_RATIO = 0.19  // 内圈小调内边界（中央空心区外缘）
const CHORD_MINOR_OUTER_RATIO = 0.34  // 内圈小调外边界（= 外圈大调内边界）
const CHORD_MAJOR_OUTER_RATIO = 0.52  // 外圈大调外边界

// ============ 视觉反馈带半径比（按下高亮的实际色块边界）============
const VISUAL_MINOR_INNER_RATIO = 0.195
const VISUAL_MINOR_OUTER_RATIO = 0.322
const VISUAL_MAJOR_INNER_RATIO = 0.324
const VISUAL_MAJOR_OUTER_RATIO = 0.493

// ============ 中央 logo ============
const LOGO_DIAMETER_RATIO = 0.27      // logo 边长 / 圆盘直径
const LOGO_OFFSET_X_RATIO = 0.016     // logo 相对圆心水平左移量 / 直径

// ============ 调位与文字 ============
const KEY_NAMES = ['C', 'G', 'D', 'A', 'E', 'B', 'F#', 'Db', 'Ab', 'Eb', 'Bb', 'F']
const RELATIVE_MINOR_NAMES = ['Am', 'Em', 'Bm', 'F#m', 'C#m', 'G#m', 'D#m', 'Bbm', 'Fm', 'Cm', 'Gm', 'Dm']
const KEY_SLOT_DEGREES = 30           // 相邻调位夹角
const KEY_OUTER_RADIUS_RATIO = 0.4114 // 外圈大调名文字带中心半径 / 直径
const KEY_INNER_RADIUS_RATIO = 0.2651 // 内圈小调名文字带中心半径 / 直径
const KEY_OUTER_TEXT_RATIO = 0.10     // 外圈大调名字号 / 直径
const KEY_INNER_TEXT_RATIO = 0.064    // 内圈小调名字号 / 直径
const KEY_SHADOW_OFFSET_RATIO = 0.006 // 调名文字阴影偏移量 / 直径

// 音频文件名：键名 ASCII 化，与 res/raw 一致（F#→fs、Db→db）
const KEY_FILES = ['c', 'g', 'd', 'a', 'e', 'b', 'fs', 'db', 'ab', 'eb', 'bb', 'f']
const MINOR_FILES = ['am', 'em', 'bm', 'fsm', 'csm', 'gsm', 'dsm', 'bbm', 'fm', 'cm', 'gm', 'dm']

// ============ 级数标记（固定于框架层，不随圆盘旋转）============
const DEGREE_MARKERS = [
  // 组1：外圈大调级数（圆盘边框上方）
  { text: 'I', clockAngle: 0, radiusRatio: 0.52, textSizeRatio: 0.055 },
  { text: 'V', clockAngle: 30, radiusRatio: 0.52, textSizeRatio: 0.05 },
  { text: 'IV', clockAngle: 330, radiusRatio: 0.52, textSizeRatio: 0.05 },
  // 组2：小写级数（中央空心圈）
  { text: 'vi', clockAngle: 0, radiusRatio: 0.17, textSizeRatio: 0.04 },
  { text: 'iii', clockAngle: 30, radiusRatio: 0.17, textSizeRatio: 0.04 },
  { text: 'vii', clockAngle: 60, radiusRatio: 0.155, textSizeRatio: 0.04 },
  { text: 'ii', clockAngle: 330, radiusRatio: 0.17, textSizeRatio: 0.04 }
]

module.exports = {
  SNAP_ANIM_DURATION,
  PRESSED_DOWN_DURATION_MS,
  PRESSED_UP_DURATION_MS,
  PRESSED_CANCEL_DURATION_MS,
  PRESSED_MAX_ALPHA,
  PRESSED_ANGLE_INSET,
  FLASH_MAX_ALPHA,
  FLASH_DURATION_MS,
  FLING_SAMPLE_COUNT,
  FLING_FRICTION,
  FLING_MIN_VELOCITY,
  FLING_STOP_VELOCITY,
  VELOCITY_SAMPLE_MAX_GAP_MS,
  TAP_MAX_DURATION_MS,
  TOUCH_SLOP,
  TIMBRE_COUNT,
  EG_TIMBRE_INDEX,
  EG_TIMBRE_VOLUME,
  TIMBRE_SUFFIXES,
  CHORD_MINOR_INNER_RATIO,
  CHORD_MINOR_OUTER_RATIO,
  CHORD_MAJOR_OUTER_RATIO,
  VISUAL_MINOR_INNER_RATIO,
  VISUAL_MINOR_OUTER_RATIO,
  VISUAL_MAJOR_INNER_RATIO,
  VISUAL_MAJOR_OUTER_RATIO,
  LOGO_DIAMETER_RATIO,
  LOGO_OFFSET_X_RATIO,
  KEY_NAMES,
  RELATIVE_MINOR_NAMES,
  KEY_SLOT_DEGREES,
  KEY_OUTER_RADIUS_RATIO,
  KEY_INNER_RADIUS_RATIO,
  KEY_OUTER_TEXT_RATIO,
  KEY_INNER_TEXT_RATIO,
  KEY_SHADOW_OFFSET_RATIO,
  KEY_FILES,
  MINOR_FILES,
  DEGREE_MARKERS
}