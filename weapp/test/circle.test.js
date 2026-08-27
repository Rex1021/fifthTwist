// 核心逻辑单测：node test/circle.test.js
// 验证 CircleModel 算法与 Android 版一致（角度/拖动/命中/吸附/惯性/tap 判定）。
const assert = require('assert')
const { CircleModel } = require('../utils/circle')
const C = require('../utils/config')

// 测试几何：直径 1000、圆心 (500,500)。半径分带：小调 [190,340)、大调 [340,520]
function makeModel(rotation = 0) {
  const m = new CircleModel({ centerX: 500, centerY: 500, diameter: 1000, touchSlop: 8 })
  m.rotationAngle = rotation
  return m
}

const near = (a, b, eps = 1e-3) => Math.abs(a - b) < eps

// ---------- angleOf ----------
{
  const m = makeModel()
  // 12 点 = -90°（屏幕数学角）、3 点 = 0°
  assert(near(m.angleOf(500, 100), -90), '12点应为 -90°')
  assert(near(m.angleOf(600, 500), 0), '3点应为 0°')
  // 手指 12 点→3 点：delta 应 +90°（AGENTS.md 验证标准）
  assert(near(m.angleOf(600, 500) - m.angleOf(500, 100), 90), '12点→3点 delta 应 +90°')
}

// ---------- 拖动跟手 ----------
{
  const m = makeModel()
  m.beginGesture(500, 100, 0) // 12 点
  m.moveGesture(600, 500, 10) // 3 点
  assert(m.gestureDragged, '大位移应判定为拖动')
  assert(near(m.rotationAngle, 90), `顺时针拖动 90°，实际 ${m.rotationAngle}`)
}

// ---------- 小位移不判定拖动 ----------
{
  const m = makeModel()
  m.beginGesture(500, 200, 0)
  m.moveGesture(500, 205, 10) // 位移 5 < touchSlop 8
  assert(!m.gestureDragged, '小位移不应判定为拖动')
}

// ---------- ±180 跳变修正 ----------
{
  const m = makeModel()
  // 起始角 -170°（12 点左侧），移动到 170°（9 点附近），原始差 340° 应修正为 -20°
  m.beginGesture(205, 448, 0)
  m.moveGesture(205, 552, 10)
  assert(near(m.rotationAngle, -20, 0.01), `跨越 ±180 边界应修正，实际 ${m.rotationAngle}`)
}

// ---------- slotIndexAt（旋转角为 0）----------
{
  const m = makeModel()
  assert(m.slotIndexAt(500, 100) === 0, '12点应映射到 k=0（C）') // 12 点
  const x1 = 500 + 400 * Math.sin(30 * Math.PI / 180)
  const y1 = 500 - 400 * Math.cos(30 * Math.PI / 180)
  assert(m.slotIndexAt(x1, y1) === 1, '1 点方向应映射到 k=1（G）')
  assert(m.slotIndexAt(500, 900) === 6, '6 点方向应映射到 k=6（F#）')
}

// ---------- chordHitAt 半径分带 ----------
{
  const m = makeModel()
  assert(m.chordHitAt(500, 500) === null, '圆心空心区不应命中')
  assert(m.chordHitAt(500, 1100) === null, '圆盘外不应命中') // r=600 > 520
  const inner = m.chordHitAt(500, 200) // r=300 → 小调
  assert(inner && inner.isMinor === true && inner.k === 0, '内圈应判小调')
  const outer = m.chordHitAt(500, 900) // r=400 → 大调
  assert(outer && outer.isMinor === false && outer.k === 6, '外圈应判大调')
}

// ---------- pressedSectorAt 视觉半径带 ----------
{
  const m = makeModel()
  const p = m.pressedSectorAt(500, 200) // 小调
  assert(p && near(p.innerR, 1000 * C.VISUAL_MINOR_INNER_RATIO), '小调内半径应为 VISUAL_MINOR_INNER_RATIO')
  assert(near(p.outerR, 1000 * C.VISUAL_MINOR_OUTER_RATIO), '小调外半径应为 VISUAL_MINOR_OUTER_RATIO')
}

// ---------- tap 判定 ----------
{
  const m = makeModel()
  m.beginGesture(500, 200, 0)
  const res = m.endGesture(500, 200, 50) // 50ms、无位移
  assert(res.kind === 'tap' && res.k === 0 && res.isMinor === true, '短按无位移应判定 tap 并命中和弦')
}

// 时长超阈值 → 非 tap
{
  const m = makeModel()
  m.beginGesture(500, 200, 0)
  const res = m.endGesture(500, 200, 300) // 300ms > 250
  assert(res.kind !== 'tap', '超时不应判定 tap')
}

// ---------- 吸附目标 ----------
{
  const m = makeModel()
  m.rotationAngle = 44
  m.startSnap()
  m.snapTick(Date.now() + 400) // 推进足够时间完成动画
  assert(near(m.rotationAngle, 30), `44 应吸附到 30，实际 ${m.rotationAngle}`)
}

// 已接近目标直接落位
{
  const m = makeModel()
  m.rotationAngle = 30.2
  m.startSnap()
  assert(near(m.rotationAngle, 30), '接近目标应直接落位')
  assert(!m.snapActive, '直接落位后不应处于吸附动画中')
}

// ---------- 惯性衰减收敛并转入吸附 ----------
{
  const m = makeModel()
  m.startFling(1000)
  let guard = 0
  while (m.flingActive && guard < 5000) {
    m.flingTick(16)
    guard++
  }
  assert(guard < 5000, '惯性应收敛，未卡死')
  // 惯性结束后转入吸附，继续推进吸附动画直到完成
  guard = 0
  while (m.snapActive && guard < 500) {
    m.snapTick(Date.now() + 400)
    guard++
  }
  assert(near(m.rotationAngle % 30, 0, 0.01), '惯性结束后应吸附到 30 度整数倍')
}

// ---------- computeReleaseVelocity ----------
{
  const m = makeModel()
  m.sampleTimes = [0, 100, 200]
  m.sampleAngles = [0, 50, 100]
  assert(near(m.computeReleaseVelocity(300), 500), '最近两样本应得 500 度/秒')
  assert(m.computeReleaseVelocity(500) === 0, '停顿超阈值应视为慢速')
}

console.log('全部单测通过 ✅')