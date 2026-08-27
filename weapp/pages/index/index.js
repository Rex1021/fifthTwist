// 五度圈页面逻辑：Canvas 2D 绘制 + 触摸驱动 + 动画循环 + 音频播放。
// 绘制管线顺序与 Android onDraw 一致：阴影 → 圆盘(旋转) → 按下反馈 → 调名 → logo → 框架 → 级数标记。
const C = require('../../utils/config')
const { CircleModel } = require('../../utils/circle')

const RAD = Math.PI / 180

/** 和弦播放器：24 个 InnerAudioContext（当前音色 12 大调 + 12 小调），切音色改 src。 */
class AudioPlayer {
  constructor() {
    this.timbre = 0
    this.pool = []
    for (let i = 0; i < 24; i++) {
      const ctx = wx.createInnerAudioContext()
      ctx.obeyMuteSwitch = false
      this.pool.push(ctx)
    }
    this.setTimbre(0)
  }

  setTimbre(t) {
    this.timbre = t
    const suffix = C.TIMBRE_SUFFIXES[t]
    for (let i = 0; i < 24; i++) {
      const name = i < 12 ? C.KEY_FILES[i] : C.MINOR_FILES[i - 12]
      this.pool[i].src = '/assets/audio/chord_' + name + suffix + '.mp3'
    }
  }

  play(k, isMinor) {
    const idx = isMinor ? 12 + k : k
    const ctx = this.pool[idx]
    ctx.stop() // 先停止再播放，干净重触发（与 Android SoundPool 一致）
    ctx.volume = this.timbre === C.EG_TIMBRE_INDEX ? C.EG_TIMBRE_VOLUME : 1
    ctx.play()
  }

  destroy() {
    this.pool.forEach((ctx) => ctx.destroy())
    this.pool = []
  }
}

Page({
  data: { timbre: 0 },

  // ============ 生命周期 ============

  onReady() {
    this.initCanvas()
  },

  onShow() {
    // onShow 可能先于 onReady；canvas 未就绪时无需处理
  },

  onHide() {
    if (!this.model) return
    this.model.stopAll()
    this.anims = []
    this.pressAlpha = 0
    this.flashAlpha = 0
    this.flashSector = null
    this.looping = false
  },

  onUnload() {
    if (this.player) this.player.destroy()
  },

  // ============ 初始化 ============

  initCanvas() {
    const query = wx.createSelectorQuery()
    query
      .select('#circleCanvas')
      .fields({ node: true, size: true })
      .exec((res) => {
        if (!res || !res[0] || !res[0].node) return
        const canvas = res[0].node
        const viewW = res[0].width
        const viewH = res[0].height
        const dpr = (wx.getWindowInfo && wx.getWindowInfo().pixelRatio) || wx.getSystemInfoSync().pixelRatio
        canvas.width = viewW * dpr
        canvas.height = viewH * dpr
        const ctx = canvas.getContext('2d')
        ctx.scale(dpr, dpr)

        this.canvas = canvas
        this.ctx = ctx
        this.viewW = viewW
        this.viewH = viewH

        // 复刻 onSizeChanged：直径 = min(w,h) * 0.96，居中
        this.diameter = Math.min(viewW, viewH) * 0.96
        this.centerX = viewW / 2
        this.centerY = viewH / 2
        const half = this.diameter / 2
        this.dstRect = {
          x: this.centerX - half,
          y: this.centerY - half,
          w: this.diameter,
          h: this.diameter
        }

        this.model = new CircleModel({
          centerX: this.centerX,
          centerY: this.centerY,
          diameter: this.diameter,
          touchSlop: C.TOUCH_SLOP
        })

        this.pressAlpha = 0
        this.flashAlpha = 0
        this.flashSector = null
        this.anims = []
        this.looping = false
        this.ready = false

        this.loadImages(() => {
          this.ready = true
          this.player = new AudioPlayer()
          this.draw()
        })
      })
  },

  loadImages(cb) {
    const names = ['circle_of_fifths', 'frame', 'logo']
    this.imgs = {}
    let remaining = names.length
    names.forEach((n) => {
      const img = this.canvas.createImage()
      const onDone = () => {
        remaining--
        if (remaining === 0) cb()
      }
      img.onload = onDone
      img.onerror = onDone // 某张图失败则静默降级，不阻塞整体
      img.src = '/assets/' + n + '.png'
      this.imgs[n] = img
    })
  },

  // ============ 触摸事件 ============

  onTouchStart(e) {
    if (!this.ready) return
    const t = e.touches[0]
    this.model.beginGesture(t.x, t.y, Date.now())
    if (this.model.pressedSector) {
      this.runAnim({ kind: 'press', to: C.PRESSED_MAX_ALPHA, dur: C.PRESSED_DOWN_DURATION_MS })
    } else {
      this.pressAlpha = 0
    }
    this.draw()
    this.ensureLoop()
  },

  onTouchMove(e) {
    if (!this.ready || !e.touches.length) return
    const t = e.touches[0]
    const dragged = this.model.moveGesture(t.x, t.y, Date.now())
    if (dragged) {
      this.pressAlpha = 0
    }
    this.draw()
  },

  onTouchEnd(e) {
    if (!this.ready) return
    const t = e.changedTouches[0]
    const res = this.model.endGesture(t.x, t.y, Date.now())

    if (res.kind === 'tap' && res.k >= 0 && this.player) {
      this.player.play(res.k, res.isMinor)
    }

    // 松手反馈：仍按在扇区上（未拖出）则播白色闪烁；按下层淡出
    if (this.model.pressedSector) {
      this.flashSector = this.model.pressedSector
      this.runAnim({ kind: 'flash', to: C.FLASH_MAX_ALPHA, dur: C.FLASH_DURATION_MS })
    } else {
      this.flashSector = null
    }
    this.runAnim({ kind: 'press', to: 0, dur: C.PRESSED_UP_DURATION_MS })
    this.ensureLoop()
  },

  onTouchCancel() {
    if (!this.ready) return
    this.model.stopAll()
    this.pressAlpha = 0
    this.flashSector = null
  },

  // ============ 音色切换 ============

  onTimbreTap(e) {
    const t = Number(e.currentTarget.dataset.timbre)
    if (this.player) this.player.setTimbre(t)
    this.setData({ timbre: t })
  },

  // ============ 动画循环（fling/snap/反馈 统一由 rAF 驱动）============

  ensureLoop() {
    if (this.looping || !this.ready) return
    this.looping = true
    this.lastFrame = Date.now()
    this.canvas.requestAnimationFrame(() => this.onFrame())
  },

  onFrame() {
    const now = Date.now()
    const dt = now - this.lastFrame
    this.lastFrame = now

    let still = false
    if (this.model.flingActive) still = this.model.flingTick(dt) || still
    if (this.model.snapActive) still = this.model.snapTick(now) || still

    // 反馈动画推进（easeOutCubic 近似 DecelerateInterpolator）
    for (const a of this.anims) {
      const t = Math.min((now - a.start) / a.dur, 1)
      const eased = 1 - (1 - t) * (1 - t) * (1 - t)
      a.value = a.from + (a.to - a.from) * eased
      if (a.kind === 'press') this.pressAlpha = a.value
      else this.flashAlpha = a.value
      if (t >= 1) a.done = true
    }
    this.anims = this.anims.filter((a) => !a.done)
    still = this.anims.length > 0 || still

    this.draw()

    if (still) {
      this.canvas.requestAnimationFrame(() => this.onFrame())
    } else {
      this.looping = false
    }
  },

  /** 反馈动画请求：同一 kind 已有动画则从当前值续接，避免跳变。 */
  runAnim(item) {
    const now = Date.now()
    const existing = this.anims.find((a) => a.kind === item.kind)
    if (existing) {
      existing.from = existing.value
      existing.to = item.to
      existing.dur = item.dur
      existing.start = now
      existing.done = false
    } else {
      const base = item.kind === 'press' ? this.pressAlpha : this.flashAlpha
      this.anims.push({
        kind: item.kind,
        from: base,
        to: item.to,
        dur: item.dur,
        start: now,
        value: base,
        done: false
      })
    }
  },

  // ============ 绘制管线 ============

  draw() {
    const ctx = this.ctx
    ctx.clearRect(0, 0, this.viewW, this.viewH)
    this.drawShadow()
    this.drawCircleDisc()
    this.drawPressedFeedback()
    this.drawKeyLabels()
    this.drawLogo()
    this.drawFrame()
    this.drawDegreeMarkers()
  },

  /** 底层柔和投影：圆心略向下偏移，中心淡黑、边缘透明（对应 RadialGradient argb(24,0,0,0)）。 */
  drawShadow() {
    const ctx = this.ctx
    const r = this.diameter * 0.54
    const offY = this.diameter * 0.02
    const g = ctx.createRadialGradient(this.centerX, this.centerY + offY, 0, this.centerX, this.centerY + offY, r)
    g.addColorStop(0, 'rgba(0,0,0,0.094)')
    g.addColorStop(1, 'rgba(0,0,0,0)')
    ctx.save()
    ctx.fillStyle = g
    ctx.beginPath()
    ctx.arc(this.centerX, this.centerY + offY, r, 0, Math.PI * 2)
    ctx.fill()
    ctx.restore()
  },

  /** 圆盘：旋转绘制 + 环带边界装饰线（内圈内弧 + 外圈外弧，深灰细线）。 */
  drawCircleDisc() {
    const ctx = this.ctx
    ctx.save()
    ctx.translate(this.centerX, this.centerY)
    ctx.rotate(this.model.rotationAngle * RAD)
    ctx.translate(-this.centerX, -this.centerY)
    ctx.drawImage(this.imgs.circle_of_fifths, this.dstRect.x, this.dstRect.y, this.dstRect.w, this.dstRect.h)
    const lineW = Math.max(2, this.diameter * 0.0035)
    const rInner = this.diameter * C.VISUAL_MINOR_INNER_RATIO
    const rOuter = this.diameter * C.VISUAL_MAJOR_OUTER_RATIO
    ctx.strokeStyle = 'rgb(70,70,70)'
    ctx.lineWidth = lineW
    ctx.beginPath()
    ctx.arc(this.centerX, this.centerY, rInner, 0, Math.PI * 2)
    ctx.stroke()
    ctx.beginPath()
    ctx.arc(this.centerX, this.centerY, rOuter, 0, Math.PI * 2)
    ctx.stroke()
    ctx.restore()
  },

  /** 按下变暗 + 松手白色闪烁（世界坐标，角度显式叠加 rotationAngle）。 */
  drawPressedFeedback() {
    if (this.pressAlpha > 0 && this.model.pressedSector) {
      const p = this.model.pressedSector
      this.drawSectorOverlay(p.k, p.innerR, p.outerR, this.pressAlpha, '#000000')
    }
    if (this.flashAlpha > 0 && this.flashSector) {
      const p = this.flashSector
      this.drawSectorOverlay(p.k, p.innerR, p.outerR, this.flashAlpha, '#ffffff')
    }
  },

  /** 环形扇区叠加层：外弧顺时针 + 内弧逆时针回起点（drawArc 0°=3点、顺时针，与 Android 一致）。 */
  drawSectorOverlay(k, innerR, outerR, alpha, color) {
    const ctx = this.ctx
    const cx = this.centerX
    const cy = this.centerY
    const start = k * C.KEY_SLOT_DEGREES + this.model.rotationAngle - C.KEY_SLOT_DEGREES / 2 - 90 + C.PRESSED_ANGLE_INSET
    const sweep = C.KEY_SLOT_DEGREES - 2 * C.PRESSED_ANGLE_INSET
    const end = start + sweep
    const startRad = start * RAD
    const endRad = end * RAD

    ctx.save()
    ctx.globalAlpha = alpha
    ctx.fillStyle = color
    ctx.beginPath()
    ctx.moveTo(cx + outerR * Math.cos(startRad), cy + outerR * Math.sin(startRad))
    ctx.arc(cx, cy, outerR, startRad, endRad, false) // 外弧：顺时针
    ctx.lineTo(cx + innerR * Math.cos(endRad), cy + innerR * Math.sin(endRad))
    ctx.arc(cx, cy, innerR, endRad, startRad, true) // 内弧：逆时针回起点
    ctx.closePath()
    ctx.fill()
    ctx.restore()
  },

  /** 内外两圈调名：位置随圆盘旋转、文字始终正立（textBaseline middle 居中，对应 Android baseline 补偿）。 */
  drawKeyLabels() {
    const shadowOffset = this.diameter * C.KEY_SHADOW_OFFSET_RATIO
    this.drawLabelRing(
      C.KEY_NAMES,
      this.diameter * C.KEY_OUTER_RADIUS_RATIO,
      this.diameter * C.KEY_OUTER_TEXT_RATIO,
      true,
      shadowOffset
    )
    this.drawLabelRing(
      C.RELATIVE_MINOR_NAMES,
      this.diameter * C.KEY_INNER_RADIUS_RATIO,
      this.diameter * C.KEY_INNER_TEXT_RATIO,
      false,
      shadowOffset
    )
  },

  drawLabelRing(names, rScreen, textSize, bold, shadowOffset) {
    const ctx = this.ctx
    for (let k = 0; k < names.length; k++) {
      const rad = (this.model.rotationAngle + k * C.KEY_SLOT_DEGREES) * RAD
      const x = this.centerX + Math.sin(rad) * rScreen
      const y = this.centerY - Math.cos(rad) * rScreen
      ctx.save()
      ctx.font = (bold ? 'bold ' : '') + textSize + 'px sans-serif'
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.fillStyle = 'rgba(0,0,0,0.706)' // 阴影：argb(180,0,0,0)
      ctx.fillText(names[k], x + shadowOffset, y + shadowOffset)
      ctx.fillStyle = '#ffffff'
      ctx.fillText(names[k], x, y)
      ctx.restore()
    }
  },

  /** 中央 logo：固定正立，整体左移 LOGO_OFFSET_X_RATIO*d。 */
  drawLogo() {
    const size = this.diameter * C.LOGO_DIAMETER_RATIO
    const half = size / 2
    const offX = this.diameter * C.LOGO_OFFSET_X_RATIO
    this.ctx.drawImage(this.imgs.logo, this.centerX - half - offX, this.centerY - half, size, size)
  },

  /** 顶层框架：始终静止，不旋转。 */
  drawFrame() {
    this.ctx.drawImage(this.imgs.frame, this.dstRect.x, this.dstRect.y, this.dstRect.w, this.dstRect.h)
  },

  /** 级数标记：固定于框架层之上，最上层，深灰加粗。 */
  drawDegreeMarkers() {
    const ctx = this.ctx
    for (const m of C.DEGREE_MARKERS) {
      const rad = m.clockAngle * RAD
      const r = this.diameter * m.radiusRatio
      const x = this.centerX + Math.sin(rad) * r
      const y = this.centerY - Math.cos(rad) * r
      ctx.save()
      ctx.font = 'bold ' + this.diameter * m.textSizeRatio + 'px sans-serif'
      ctx.textAlign = 'center'
      ctx.textBaseline = 'middle'
      ctx.fillStyle = '#2c2c2c'
      ctx.fillText(m.text, x, y)
      ctx.restore()
    }
  }
})