// 五度圈核心逻辑模型（纯 JS，无 canvas/微信 API 依赖，可 node 直接 require 单测）。
// 算法与 Android 版 CircleOfFifthsView.kt 逐一对应：
//   angleOf / 拖动累加 / ±180 跳变修正 / touchSlop / 角速度采样 / 惯性衰减 / 吸附 / 命中判定。
const C = require('./config')

const RAD = Math.PI / 180

class CircleModel {
  /**
   * @param {number} opts.centerX 圆心屏幕坐标 X
   * @param {number} opts.centerY 圆心屏幕坐标 Y
   * @param {number} opts.diameter 圆盘直径（逻辑像素）
   * @param {number} opts.touchSlop 拖动判定阈值（逻辑像素）
   */
  constructor(opts) {
    this.centerX = opts.centerX
    this.centerY = opts.centerY
    this.diameter = opts.diameter
    this.touchSlop = opts.touchSlop != null ? opts.touchSlop : C.TOUCH_SLOP

    this.rotationAngle = 0 // 连续积累，不 mod 360

    // 手势状态
    this.gestureStartAngle = 0
    this.gestureStartRotation = 0
    this.gestureDragged = false
    this.downX = 0
    this.downY = 0
    this.downTime = 0

    // 角速度采样缓冲（保留最近 FLING_SAMPLE_COUNT 个）
    this.sampleTimes = []
    this.sampleAngles = []

    // 惯性 / 吸附状态
    this.flingVelocity = 0
    this.flingActive = false
    this.snapFrom = 0
    this.snapTarget = 0
    this.snapStart = 0
    this.snapActive = false

    // 按下反馈几何（由 pressedSectorAt 在按下时快照；动画由 UI 层驱动）
    this.pressedSector = null // {k, isMinor, innerR, outerR}
  }

  // ============ 角度 ============

  /** 某点相对圆心在屏幕坐标系下的角度（度）。与 Kotlin angleOf 完全一致。 */
  angleOf(x, y) {
    return Math.atan2(y - this.centerY, x - this.centerX) / RAD
  }

  // ============ 手势 ============

  /** 手指按下：记录基准角度/旋转、按下位置时间、采样与按下反馈几何。 */
  beginGesture(x, y, now) {
    this.stopAll()
    this.gestureStartAngle = this.angleOf(x, y)
    this.gestureStartRotation = this.rotationAngle
    this.downX = x
    this.downY = y
    this.downTime = now
    this.gestureDragged = false
    this.sampleTimes = []
    this.sampleAngles = []
    this.pressedSector = this.pressedSectorAt(x, y)
  }

  /**
   * 手指移动：滑出 touchSlop 判定为拖动（取消按下反馈）；否则累加旋转角（跟手）。
   * @return {boolean} 是否已判定为拖动
   */
  moveGesture(x, y, now) {
    if (!this.gestureDragged) {
      const dist = Math.hypot(x - this.downX, y - this.downY)
      if (dist > this.touchSlop) {
        this.gestureDragged = true
        this.pressedSector = null
      }
    }

    const currentAngle = this.angleOf(x, y)
    let delta = currentAngle - this.gestureStartAngle
    // 修正 ±180 度跳变：跨越 -180/180 边界时补正一整圈
    if (delta > 180) delta -= 360
    if (delta < -180) delta += 360

    // 手指顺时针拖动 → delta 增大 → 圆盘顺时针旋转（跟手）
    this.rotationAngle = this.gestureStartRotation + delta

    // 记录角速度采样样本
    this.sampleTimes.push(now)
    this.sampleAngles.push(this.rotationAngle)
    if (this.sampleTimes.length > C.FLING_SAMPLE_COUNT) {
      this.sampleTimes.shift()
      this.sampleAngles.shift()
    }
    return this.gestureDragged
  }

  /**
   * 手指抬起：统一判定松手行为。
   * @return {{kind: string, k?: number, isMinor?: boolean}} kind: 'tap'|'fling'|'snap'
   */
  endGesture(x, y, now) {
    const duration = now - this.downTime
    const dist = Math.hypot(x - this.downX, y - this.downY)
    // tap 判定：按下时长 < TAP_MAX 且位移 <= touchSlop
    if (duration <= C.TAP_MAX_DURATION_MS && dist <= this.touchSlop) {
      const hit = this.chordHitAt(x, y)
      return { kind: 'tap', k: hit ? hit.k : -1, isMinor: hit ? hit.isMinor : false }
    }

    const velocity = this.computeReleaseVelocity(now)
    if (Math.abs(velocity) < C.FLING_MIN_VELOCITY) {
      this.startSnap()
      return { kind: 'snap' }
    }
    this.startFling(velocity)
    return { kind: 'fling' }
  }

  /** 用松手前最近两个移动样本估算角速度（度/秒）。 */
  computeReleaseVelocity(now) {
    const n = this.sampleTimes.length
    if (n < 2) return 0
    // 松手前已停顿超过阈值 → 视为慢速
    if (now - this.sampleTimes[n - 1] > C.VELOCITY_SAMPLE_MAX_GAP_MS) return 0
    const dt = this.sampleTimes[n - 1] - this.sampleTimes[n - 2]
    if (dt <= 0) return 0
    return (this.sampleAngles[n - 1] - this.sampleAngles[n - 2]) / dt * 1000
  }

  // ============ 惯性 ============

  startFling(initialVelocity) {
    this.flingActive = true
    this.flingVelocity = initialVelocity
  }

  /**
   * 惯性单帧推进（每帧调用一次，UI 层由 requestAnimationFrame 驱动）。
   * 指数衰减 velocity *= friction^(dt*60)，帧率无关，与 Kotlin 一致。
   * @param {number} dtMs 距上一帧的毫秒数
   * @return {boolean} true 继续滚动；false 已停止（已转入吸附）
   */
  flingTick(dtMs) {
    const dt = Math.max(dtMs, 1) / 1000
    this.rotationAngle += this.flingVelocity * dt
    this.flingVelocity *= Math.pow(C.FLING_FRICTION, dt * 60)
    if (Math.abs(this.flingVelocity) < C.FLING_STOP_VELOCITY) {
      this.flingActive = false
      this.startSnap()
      return false
    }
    return true
  }

  // ============ 吸附 ============

  /** 开始吸附：目标为最近 30 度整数倍；已足够接近则直接落位。 */
  startSnap() {
    const target = Math.round(this.rotationAngle / C.KEY_SLOT_DEGREES) * C.KEY_SLOT_DEGREES
    if (Math.abs(target - this.rotationAngle) < 0.5) {
      this.rotationAngle = target
      this.snapActive = false
      return
    }
    this.snapActive = true
    this.snapFrom = this.rotationAngle
    this.snapTarget = target
    this.snapStart = Date.now()
  }

  /**
   * 吸附单帧推进（减速缓出，近似 Android DecelerateInterpolator = easeOutCubic）。
   * @param {number} now 当前时间戳（ms）
   * @return {boolean} true 动画进行中；false 已完成
   */
  snapTick(now) {
    if (!this.snapActive) return false
    const t = Math.min((now - this.snapStart) / C.SNAP_ANIM_DURATION, 1)
    const eased = 1 - (1 - t) * (1 - t) * (1 - t)
    this.rotationAngle = this.snapFrom + (this.snapTarget - this.snapFrom) * eased
    if (t >= 1) {
      this.rotationAngle = this.snapTarget
      this.snapActive = false
      return false
    }
    return true
  }

  /** 打断惯性/吸附动画（手指按下时调用）。 */
  stopAll() {
    this.flingActive = false
    this.flingVelocity = 0
    this.snapActive = false
  }

  // ============ 命中判定 ============

  /** 点击点对应的调位索引 k（0..11）。与 Kotlin slotIndexAt 一致。 */
  slotIndexAt(x, y) {
    const dx = x - this.centerX
    const dy = y - this.centerY
    // 屏幕时钟角（度）：0=12点、顺时针。atan2(dx, -dy) 使 12 点方向返回 0
    let clock = Math.atan2(dx, -dy) / RAD
    const clockNorm = ((clock % 360) + 360) % 360
    // 圆盘本地角 = 屏幕时钟角 - 旋转角
    const discAngle = ((clockNorm - this.rotationAngle) % 360 + 360) % 360
    // 色块中心在 30k 度，加 15 度偏移后取整即得最近扇区索引
    return (((discAngle + 15) | 0) % 360) / 30 | 0
  }

  /**
   * 点击位置对应的和弦信息。
   * @return {{k:number,isMinor:boolean}|null} 中央空心区或圆盘之外返回 null
   */
  chordHitAt(x, y) {
    if (this.diameter <= 0) return null
    const r = Math.hypot(x - this.centerX, y - this.centerY)
    const minorInnerR = this.diameter * C.CHORD_MINOR_INNER_RATIO
    const minorOuterR = this.diameter * C.CHORD_MINOR_OUTER_RATIO
    const majorOuterR = this.diameter * C.CHORD_MAJOR_OUTER_RATIO
    if (r < minorInnerR || r > majorOuterR) return null
    const isMinor = r < minorOuterR
    return { k: this.slotIndexAt(x, y), isMinor }
  }

  /** 按下反馈扇区几何（视觉半径带，略内缩对齐实际色块边界）。 */
  pressedSectorAt(x, y) {
    const hit = this.chordHitAt(x, y)
    if (!hit) return null
    const innerR = hit.isMinor
      ? this.diameter * C.VISUAL_MINOR_INNER_RATIO
      : this.diameter * C.VISUAL_MAJOR_INNER_RATIO
    const outerR = hit.isMinor
      ? this.diameter * C.VISUAL_MINOR_OUTER_RATIO
      : this.diameter * C.VISUAL_MAJOR_OUTER_RATIO
    return { k: hit.k, isMinor: hit.isMinor, innerR, outerR }
  }
}

module.exports = { CircleModel }