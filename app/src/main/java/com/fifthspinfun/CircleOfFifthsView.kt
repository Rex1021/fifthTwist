package com.fifthspinfun

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Parcel
import android.os.Parcelable
import android.os.SystemClock
import android.util.AttributeSet
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * 五度圈自定义 View。
 *
 * 结构：底层是可旋转的五度圈圆盘（circle），顶层是始终静止的扇形镂空框架（frame）。
 * 手指拖动时圆盘跟手旋转，松手后吸附到最近的 30 度整数倍（12 个调位）。
 */
class CircleOfFifthsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    // ============ 位图资源 ============

    /** 五度圈圆盘原始位图（可旋转底层） */
    private var sourceCircle: Bitmap? = null

    /** 扇形镂空框架原始位图（静止顶层） */
    private var sourceFrame: Bitmap? = null

    /** 按目标直径预缩放后的圆盘位图，避免每帧重复缩放 */
    private var scaledCircle: Bitmap? = null

    /** 按目标直径预缩放后的框架位图 */
    private var scaledFrame: Bitmap? = null

    /** 中央 logo 原始位图（固定正立，不随圆盘旋转） */
    private var sourceLogo: Bitmap? = null

    /** 按 logo 目标边长预缩放后的 logo 位图 */
    private var scaledLogo: Bitmap? = null

    /** logo 目标矩形（居中于圆心，onSizeChanged 中计算） */
    private val logoRect = RectF()

    /** 圆盘底部柔和投影画笔（在 onSizeChanged 中创建，避免 onDraw 分配对象） */
    private var shadowPaint: Paint? = null

    // ============ 扇区按下反馈 ============

    /** 扇区按下反馈画笔：深色半透明叠加，alpha 由动画控制 */
    private val pressPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(255, 0, 0, 0)
        style = Paint.Style.FILL
    }

    /** 松手闪烁画笔：白色半透明叠加 */
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(255, 255, 255, 255)
        style = Paint.Style.FILL
    }

    /** 环带边界装饰线画笔：白色细线，永久绘制在转盘上（随盘旋转） */
    private val edgeLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(255, 255, 255, 255)
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }

    /** 当前按下扇区的调位索引 k（0..11），-1 表示无按下反馈 */
    private var pressedK = -1

    /** 当前按下扇区是否为小调（内圈） */
    private var pressedIsMinor = false

    /** 当前按下扇区的内半径（视觉对齐用，可能略小于点击判定带） */
    private var pressedInnerR = 0f

    /** 当前按下扇区的外半径（视觉对齐用，可能略小于点击判定带） */
    private var pressedOuterR = 0f

    /** 当前按下叠加透明度（0..1） */
    private var pressedAlpha = 0f

    /** 按下/抬起透明度动画 */
    private var pressAnimator: ValueAnimator? = null

    /** 松手闪烁层：缓存扇区几何（独立于按下状态，弹起后仍可渐隐） */
    private var flashK = -1
    private var flashIsMinor = false
    private var flashInnerR = 0f
    private var flashOuterR = 0f
    private var flashAlpha = 0f
    private var flashAnimator: ValueAnimator? = null

    /** 当前手势是否已超出 touchSlop 进入拖动；true 时取消按下反馈 */
    private var gestureDragged = false

    // ============ 尺寸与几何 ============

    /** 圆盘直径（像素），取 view 宽高较小值并预留约 2% 内边距 */
    private var diameter = 0f

    /** 圆心 X 坐标（屏幕坐标） */
    private var centerX = 0f

    /** 圆心 Y 坐标（屏幕坐标） */
    private var centerY = 0f

    /** 绘制目标矩形（居中正方形），两张位图共用，保证圆心半径完全一致 */
    private val dstRect = RectF()

    // ============ 旋转状态 ============

    /**
     * 当前旋转角度（度）。
     * 内部连续积累，不做 mod 360，保证跨 360 度连续拖动不跳变。
     * 正角度为顺时针（屏幕坐标系下 canvas.rotate 正向即顺时针）。
     */
    private var rotationAngle = 0f

    // ============ 手势状态 ============

    /** 当前跟踪的手指指针 id（多点触控时只跟踪第一个按下的手指） */
    private var activePointerId = INVALID_POINTER_ID

    /** 手指按下瞬间记录的基准角度（屏幕坐标） */
    private var gestureStartAngle = 0f

    /** 手指按下瞬间记录的基准旋转值 */
    private var gestureStartRotation = 0f

    /** 进行中的吸附动画，拖动开始时需要取消 */
    private var snapAnimator: ValueAnimator? = null

    // ============ 惯性（fling）状态 ============

    /** 角速度采样：时间戳队列，保留最近 FLING_SAMPLE_COUNT 个移动样本 */
    private val sampleTimes = LongArray(FLING_SAMPLE_COUNT)

    /** 角速度采样：累计旋转角队列，与 sampleTimes 一一对应 */
    private val sampleAngles = FloatArray(FLING_SAMPLE_COUNT)

    /** 已记录的样本数量（0..FLING_SAMPLE_COUNT，满后保持 FLING_SAMPLE_COUNT） */
    private var sampleCount = 0

    /** 惯性滚动中的当前角速度（度/秒），0 表示未在惯性滚动 */
    private var flingVelocity = 0f

    /** 惯性滚动的帧回调，用于逐帧更新角度与速度 */
    private var flingCallback: Choreographer.FrameCallback? = null

    /** 惯性滚动上一帧的时间戳（ms），用于计算帧间隔 dt */
    private var lastFrameTime = 0L

    // ============ 调名文字 ============

    /** 外圈大调名主画笔：白色加粗，突出显示，始终正立 */
    private val outerTextPaint = Paint().apply {
        isAntiAlias = true
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    /** 外圈大调名阴影画笔：深色偏移字，保证亮色带上的可读性 */
    private val outerShadowPaint = Paint().apply {
        isAntiAlias = true
        color = Color.argb(180, 0, 0, 0)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    /** 内圈小调名主画笔：白色不加粗，层次略弱于大调名 */
    private val innerTextPaint = Paint().apply {
        isAntiAlias = true
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT
    }

    /** 内圈小调名阴影画笔：深色偏移字，保证深色带上的可读性 */
    private val innerShadowPaint = Paint().apply {
        isAntiAlias = true
        color = Color.argb(180, 0, 0, 0)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT
    }

    /** 外圈文字垂直居中所需的 baseline 偏移量（在 onSizeChanged 中随字号计算一次） */
    private var outerTextBaselineOffset = 0f

    /** 内圈文字垂直居中所需的 baseline 偏移量（在 onSizeChanged 中随字号计算一次） */
    private var innerTextBaselineOffset = 0f

    // ============ 级数标记 ============

    /**
     * 级数标记画笔：深灰色、加粗、抗锯齿、居中。
     * 固定于框架层（不随圆盘旋转），浅色背景上用深色字即可，无需阴影。
     * 各标记字号不同，绘制时按 DEGREE_MARKERS 中每个标记的字号比切换 textSize。
     */
    private val degreeTextPaint = Paint().apply {
        isAntiAlias = true
        color = Color.rgb(0x2C, 0x2C, 0x2C)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    // ============ 和弦播放（SoundPool） ============

    /** 和弦播放器 */
    private var soundPool: SoundPool? = null

    /**
     * 大调和弦 soundId 数组，维度 [timbre][k]：
     * timbre 0=钢琴、1=木吉他、2=电吉他；k=调位，与 KEY_NAMES 顺序严格对齐。
     */
    private val majorSoundIds = Array(TIMBRE_COUNT) { IntArray(12) }

    /**
     * 小调和弦 soundId 数组，维度 [timbre][k]，与 RELATIVE_MINOR_NAMES 顺序严格对齐。
     */
    private val minorSoundIds = Array(TIMBRE_COUNT) { IntArray(12) }

    /** 当前音色索引（0=钢琴、1=木吉他、2=电吉他），默认钢琴 */
    private var currentTimbre = 0

    /** 已加载完成的 soundId 集合（SoundPool 加载是异步的，加载完前不播放） */
    private val loadedSoundIds = mutableSetOf<Int>()

    // ============ tap（点击）判定状态 ============

    /** 手指按下时刻（ms，eventTime 基准），用于与抬起时刻比较判定 tap */
    private var downTime = 0L

    /** 手指按下位置 X（屏幕坐标） */
    private var downX = 0f

    /** 手指按下位置 Y（屏幕坐标） */
    private var downY = 0f

    init {
        // 解码两张位图；失败时静默降级（保持 null，仅绘制不出的内容，不崩溃）
        sourceCircle = decodeBitmapSafe(R.drawable.circle_of_fifths)
        sourceFrame = decodeBitmapSafe(R.drawable.frame)
        // 中央 logo：固定正立显示在中心空心圈内
        sourceLogo = decodeBitmapSafe(R.drawable.logo)
        // 初始化和弦播放器（SoundPool + 加载 24 个和弦资源）
        initChordPlayer()
        // 无背景色即可，背景由布局/主题提供
    }

    /**
     * 安全解码 drawable 资源为 Bitmap。
     * 解码失败（资源不存在、损坏等）返回 null，由调用方静默处理。
     */
    private fun decodeBitmapSafe(resId: Int): Bitmap? {
        return try {
            BitmapFactory.decodeResource(resources, resId)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 初始化和弦播放器：创建 SoundPool 并加载三套音色共 72 个合成和弦资源。
     *
     * 三套音色（timbre 维度）：0=钢琴（无后缀）、1=木吉他（_ag 后缀）、2=电吉他（_eg 后缀）。
     * 每套的加载顺序与 KEY_NAMES / RELATIVE_MINOR_NAMES 严格对齐（索引即调位 k）：
     * 大调 C,G,D,A,E,B,F#,Db,Ab,Eb,Bb,F；小调 Am,Em,Bm,F#m,C#m,G#m,D#m,Bbm,Fm,Cm,Gm,Dm。
     * load 是异步的，用 OnLoadCompleteListener 跟踪已加载 id，加载完前点击不发声。
     */
    private fun initChordPlayer() {
        val pool = SoundPool.Builder()
            .setMaxStreams(3)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .build()
        soundPool = pool

        // 记录加载完成的 soundId，避免加载中播放（play 未加载完返回 0 不发声）
        pool.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) {
                loadedSoundIds.add(sampleId)
            }
        }

        // 三套音色的大调资源 id，[timbre][k]，每套按 KEY_NAMES 顺序
        val majorResByTimbre = arrayOf(
            intArrayOf( // 0=钢琴
                R.raw.chord_c, R.raw.chord_g, R.raw.chord_d, R.raw.chord_a,
                R.raw.chord_e, R.raw.chord_b, R.raw.chord_fs, R.raw.chord_db,
                R.raw.chord_ab, R.raw.chord_eb, R.raw.chord_bb, R.raw.chord_f
            ),
            intArrayOf( // 1=木吉他
                R.raw.chord_c_ag, R.raw.chord_g_ag, R.raw.chord_d_ag, R.raw.chord_a_ag,
                R.raw.chord_e_ag, R.raw.chord_b_ag, R.raw.chord_fs_ag, R.raw.chord_db_ag,
                R.raw.chord_ab_ag, R.raw.chord_eb_ag, R.raw.chord_bb_ag, R.raw.chord_f_ag
            ),
            intArrayOf( // 2=电吉他
                R.raw.chord_c_eg, R.raw.chord_g_eg, R.raw.chord_d_eg, R.raw.chord_a_eg,
                R.raw.chord_e_eg, R.raw.chord_b_eg, R.raw.chord_fs_eg, R.raw.chord_db_eg,
                R.raw.chord_ab_eg, R.raw.chord_eb_eg, R.raw.chord_bb_eg, R.raw.chord_f_eg
            )
        )

        // 三套音色的小调资源 id，[timbre][k]，每套按 RELATIVE_MINOR_NAMES 顺序
        val minorResByTimbre = arrayOf(
            intArrayOf( // 0=钢琴
                R.raw.chord_am, R.raw.chord_em, R.raw.chord_bm, R.raw.chord_fsm,
                R.raw.chord_csm, R.raw.chord_gsm, R.raw.chord_dsm, R.raw.chord_bbm,
                R.raw.chord_fm, R.raw.chord_cm, R.raw.chord_gm, R.raw.chord_dm
            ),
            intArrayOf( // 1=木吉他
                R.raw.chord_am_ag, R.raw.chord_em_ag, R.raw.chord_bm_ag, R.raw.chord_fsm_ag,
                R.raw.chord_csm_ag, R.raw.chord_gsm_ag, R.raw.chord_dsm_ag, R.raw.chord_bbm_ag,
                R.raw.chord_fm_ag, R.raw.chord_cm_ag, R.raw.chord_gm_ag, R.raw.chord_dm_ag
            ),
            intArrayOf( // 2=电吉他
                R.raw.chord_am_eg, R.raw.chord_em_eg, R.raw.chord_bm_eg, R.raw.chord_fsm_eg,
                R.raw.chord_csm_eg, R.raw.chord_gsm_eg, R.raw.chord_dsm_eg, R.raw.chord_bbm_eg,
                R.raw.chord_fm_eg, R.raw.chord_cm_eg, R.raw.chord_gm_eg, R.raw.chord_dm_eg
            )
        )

        for (timbre in 0 until TIMBRE_COUNT) {
            for (k in 0 until 12) {
                majorSoundIds[timbre][k] = pool.load(context, majorResByTimbre[timbre][k], 1)
                minorSoundIds[timbre][k] = pool.load(context, minorResByTimbre[timbre][k], 1)
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return

        // 直径取宽高较小值，预留约 2% 内边距
        val rawDiameter = min(w, h).toFloat()
        diameter = rawDiameter * 0.96f

        // 居中圆心
        centerX = w / 2f
        centerY = h / 2f

        // 计算居中正方形目标矩形
        val half = diameter / 2f
        dstRect.set(
            centerX - half,
            centerY - half,
            centerX + half,
            centerY + half
        )

        // 创建柔和投影：圆心略向下偏移，中心淡黑、边缘透明，让圆盘在浅色背景上轻微浮起
        val shadowRadius = diameter * 0.54f
        val shadowOffsetY = diameter * 0.02f
        shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isDither = true
            shader = RadialGradient(
                centerX,
                centerY + shadowOffsetY,
                shadowRadius,
                intArrayOf(
                    Color.argb(24, 0, 0, 0),
                    Color.argb(0, 0, 0, 0)
                ),
                floatArrayOf(0.0f, 1.0f),
                Shader.TileMode.CLAMP
            )
        }

        // 预缩放位图：等比例缩放到直径尺寸，避免每帧缩放开销
        scaledCircle = scaleBitmapToDiameter(sourceCircle)
        scaledFrame = scaleBitmapToDiameter(sourceFrame)

        // 中央 logo：缩放到直径 0.27 倍，整体左移 0.008d（logo 构图重心偏右，左移使视觉居中）
        // （半径 0.135d，小于 frame 中心镂空窗 0.1836d 与 circle 色块内缘约 0.175d，
        // 与中央空心圈内半径 0.155d 起的组2级数标记轻微擦边，
        // 标记文字绘制在 logo 之上仍保持可读）
        val logoSize = (diameter * LOGO_DIAMETER_RATIO).toInt()
        scaledLogo = scaleBitmapToSize(sourceLogo, logoSize)
        val logoHalf = diameter * LOGO_DIAMETER_RATIO / 2f
        val logoOffsetX = diameter * LOGO_OFFSET_X_RATIO
        logoRect.set(
            centerX - logoHalf - logoOffsetX,
            centerY - logoHalf,
            centerX + logoHalf - logoOffsetX,
            centerY + logoHalf
        )

        // 两圈调名文字字号随直径缩放，并据此计算各自垂直居中所需的 baseline 偏移
        val outerTextSize = diameter * KEY_OUTER_TEXT_RATIO
        outerTextPaint.textSize = outerTextSize
        outerShadowPaint.textSize = outerTextSize

        val innerTextSize = diameter * KEY_INNER_TEXT_RATIO
        innerTextPaint.textSize = innerTextSize
        innerShadowPaint.textSize = innerTextSize

        // ascent 为负、descent 为正；中心点 = baseline + (ascent+descent)/2，
        // 反推 baseline 需上移该偏移量才能使文字垂直居中于调位中心
        outerTextBaselineOffset = baselineOffsetOf(outerTextPaint)
        innerTextBaselineOffset = baselineOffsetOf(innerTextPaint)
    }

    /**
     * 根据画笔当前字号计算文字垂直居中所需的 baseline 偏移量。
     * ascent 为负、descent 为正，文字中心 = baseline + (ascent+descent)/2，
     * 因此令 baseline 相对目标中心上移 (ascent+descent)/2 即可使文字垂直居中。
     */
    private fun baselineOffsetOf(paint: Paint): Float {
        val fm = paint.fontMetrics
        return -(fm.ascent + fm.descent) / 2f
    }

    /**
     * 将位图等比例缩放到当前直径尺寸。
     * 若源位图缺失或直径无效则返回 null。
     * 缩放时保留原图（source*），缩放结果单独持有，二者在 view 生命周期内均不手动 recycle。
     */
    private fun scaleBitmapToDiameter(source: Bitmap?): Bitmap? {
        if (source == null || diameter <= 0f) return null
        val targetSize = diameter.toInt()
        if (targetSize <= 0) return null
        // 以位图原宽为基准等比例缩放（素材为正方形）
        val scale = diameter / source.width
        val targetHeight = (source.height * scale).toInt()
        return Bitmap.createScaledBitmap(source, targetSize, targetHeight, true)
    }

    /**
     * 将正方形位图等比例缩放到指定边长（logo 用）。
     * 源位图缺失或边长无效时返回 null。
     */
    private fun scaleBitmapToSize(source: Bitmap?, targetSize: Int): Bitmap? {
        if (source == null || targetSize <= 0) return null
        return Bitmap.createScaledBitmap(source, targetSize, targetSize, true)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        val circle = scaledCircle
        val frame = scaledFrame
        if (circle == null && frame == null) return

        // ---- 底层柔和投影：在圆盘之前绘制，制造轻微浮起感 ----
        if (diameter > 0f) {
            shadowPaint?.let { paint ->
                val shadowRadius = diameter * 0.54f
                val shadowOffsetY = diameter * 0.02f
                canvas.drawCircle(centerX, centerY + shadowOffsetY, shadowRadius, paint)
            }
        }

        // ---- 底层圆盘：旋转绘制，跟手方向 ----
        // 先保存画布状态，旋转后绘制，再恢复，避免影响顶层 frame
        if (circle != null) {
            canvas.save()
            canvas.rotate(rotationAngle, centerX, centerY)
            canvas.drawBitmap(circle, null, dstRect, null)
            // 环带边界装饰线：内圈内弧 + 外圈外弧（灰色细线，转盘的固有部分）
            val lineW = max(2f, diameter * 0.0035f)
            val rInner = diameter * VISUAL_MINOR_INNER_RATIO
            val rOuter = diameter * VISUAL_MAJOR_OUTER_RATIO
            edgeLinePaint.strokeWidth = lineW
            edgeLinePaint.alpha = 255
            edgeLinePaint.color = Color.argb(255, 70, 70, 70)
            canvas.drawCircle(centerX, centerY, rInner, edgeLinePaint)
            canvas.drawCircle(centerX, centerY, rOuter, edgeLinePaint)
            canvas.restore()
        }

        // ---- 扇区按下反馈：世界坐标绘制（角度显式叠加 rotationAngle），
        // 在圆盘之上、调名文字与 frame 之下 ----
        drawPressedFeedback(canvas)

        // ---- 调名文字层：位置随圆盘旋转、文字自身始终正立 ----
        // 绘制在 frame 之前：frame 的实心部分会自然遮挡窗口外的文字，
        // 透明窗口则露出窗口内（当前应显示的调位）文字
        drawKeyLabels(canvas)

        // ---- 中央 logo：固定正立，绘制在 frame 之下 ----
        // frame 中央镂空窗（半径约 0.1836d）完全露出 logo，
        // logo 不随圆盘旋转，始终保持品牌标识朝向
        scaledLogo?.let { canvas.drawBitmap(it, null, logoRect, null) }

        // ---- 顶层框架：始终静止，不旋转 ----
        if (frame != null) {
            canvas.drawBitmap(frame, null, dstRect, null)
        }

        // ---- 级数标记：固定于框架层之上，最上层，不随圆盘旋转 ----
        drawDegreeMarkers(canvas)
    }

    /**
     * 绘制始终正立的内外两圈调名文字层。
     *
     * 素材 circle 现为内外两圈色带结构：外圈亮色带（大调名）、内圈深色带（小调名）。
     * 正立原理：每个调位文字的位置随圆盘旋转——用 rotationAngle 求出该调位当前在
     * 屏幕上的世界坐标（时钟角度 → 屏幕坐标），但文字本身不经过任何 canvas.rotate，
     * 而是直接用 canvas.drawText 在世界坐标系绘制，因此无论圆盘转到什么角度，
     * 文字始终保持水平正立（只有位置在旋转，方向不变）。
     */
    private fun drawKeyLabels(canvas: Canvas) {
        if (diameter <= 0f) return

        // 阴影偏移量，随直径等比缩放（两圈共用）
        val shadowOffset = diameter * KEY_SHADOW_OFFSET_RATIO

        // 外圈大调名：亮色带中心半径 605/1471
        drawLabelRing(
            canvas,
            names = KEY_NAMES,
            rScreen = diameter * KEY_OUTER_RADIUS_RATIO,
            baselineOffset = outerTextBaselineOffset,
            shadowOffset = shadowOffset,
            textPaint = outerTextPaint,
            shadowPaint = outerShadowPaint
        )

        // 内圈小调名：深色带中心半径 390/1471
        drawLabelRing(
            canvas,
            names = RELATIVE_MINOR_NAMES,
            rScreen = diameter * KEY_INNER_RADIUS_RATIO,
            baselineOffset = innerTextBaselineOffset,
            shadowOffset = shadowOffset,
            textPaint = innerTextPaint,
            shadowPaint = innerShadowPaint
        )
    }

    /**
     * 绘制一圈调名文字（供内外两圈复用）。
     *
     * @param names 调名列表，与 KEY_NAMES/RELATIVE_MINOR_NAMES 顺序一致
     * @param rScreen 该圈文字带中心半径（屏幕像素）
     * @param baselineOffset 该圈字号对应的垂直居中 baseline 偏移
     * @param shadowOffset 阴影偏移量（屏幕像素）
     * @param textPaint 主文字画笔（白色）
     * @param shadowPaint 阴影画笔（深色）
     */
    private fun drawLabelRing(
        canvas: Canvas,
        names: List<String>,
        rScreen: Float,
        baselineOffset: Float,
        shadowOffset: Float,
        textPaint: Paint,
        shadowPaint: Paint
    ) {
        for (k in names.indices) {
            // 该调位的时钟方向角度（度）：0 = 12 点，顺时针递增
            val absoluteAngle = rotationAngle + k * KEY_SLOT_DEGREES
            val rad = Math.toRadians(absoluteAngle.toDouble()).toFloat()

            // 时钟角度 → 屏幕坐标：X 取 sin，Y 取 -cos（屏幕 Y 轴向下）
            // 验证：k=0、rotationAngle=0 时 absoluteAngle=0 → (cx, cy - r) = 12 点 ✓
            val x = centerX + sin(rad) * rScreen
            val y = centerY - cos(rad) * rScreen
            val baseline = y + baselineOffset

            val name = names[k]
            // 两层绘制：先画深色偏移字做阴影，再画白色主文字，提升各色块上的可读性
            canvas.drawText(name, x + shadowOffset, baseline + shadowOffset, shadowPaint)
            canvas.drawText(name, x, baseline, textPaint)
        }
    }

    /**
     * 绘制级数罗马数字标记（固定于框架层，不随圆盘旋转）。
     *
     * 原理：圆盘每次松手后吸附到最近的 30 度整数倍，因此吸附后 12 个调位会
     * 与框架窗口对齐到固定位置——窗口中央始终是对应的大调，窗口内各调位相对
     * 该大调的级数关系固定不变。所以这些级数标记直接画在固定坐标系（不经任何
     * canvas.rotate），位置恒定、文字始终正立，无论圆盘当前转到哪个调都正确。
     */
    private fun drawDegreeMarkers(canvas: Canvas) {
        if (diameter <= 0f) return

        for (marker in DEGREE_MARKERS) {
            // 按该标记的字号比设置字号（组1 内 I 略大、组2 略小），
            // 并据此计算垂直居中的 baseline 偏移
            degreeTextPaint.textSize = diameter * marker.textSizeRatio
            val baselineOffset = baselineOffsetOf(degreeTextPaint)

            // 时钟角度 → 屏幕坐标（时钟 0=12 点、顺时针），与调名文字公式一致
            // 标记角度是固定值，不叠加 rotationAngle，故位置不随圆盘旋转
            val rad = Math.toRadians(marker.clockAngle.toDouble()).toFloat()
            val rScreen = diameter * marker.radiusRatio
            val x = centerX + sin(rad) * rScreen
            val y = centerY - cos(rad) * rScreen

            // 深色字画在浅色背景上，无需阴影
            canvas.drawText(marker.text, x, y + baselineOffset, degreeTextPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 第一个手指按下：记录跟踪指针与基准角度/旋转
                activePointerId = event.getPointerId(0)
                gestureStartAngle = angleOf(event.getX(0), event.getY(0))
                gestureStartRotation = rotationAngle
                // 记录 tap 判定的按下位置与时间
                downX = event.getX(0)
                downY = event.getY(0)
                downTime = event.eventTime
                gestureDragged = false
                // 打断进行中的惯性滚动与吸附动画，立即接管
                stopFling()
                snapAnimator?.cancel()
                snapAnimator = null
                // 重置角速度采样，避免旧手势样本残留
                resetVelocitySamples()
                // 在有效扇区上显示按下反馈
                setPressedSector(event.getX(0), event.getY(0))
                performClick()
                return true
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // 第二根手指按下：切换到最新按下的手指继续跟踪，并重新记录基准
                val index = event.actionIndex
                activePointerId = event.getPointerId(index)
                gestureStartAngle = angleOf(event.getX(index), event.getY(index))
                gestureStartRotation = rotationAngle
                // 记录 tap 判定的按下位置与时间（切换到新跟踪手指）
                downX = event.getX(index)
                downY = event.getY(index)
                downTime = event.eventTime
                gestureDragged = false
                // 打断惯性并重置采样，重新以新手指为基准跟踪
                stopFling()
                snapAnimator?.cancel()
                snapAnimator = null
                resetVelocitySamples()
                // 新手指位置重新设置按下反馈
                setPressedSector(event.getX(index), event.getY(index))
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (activePointerId == INVALID_POINTER_ID) return true
                // 找到跟踪手指在当前事件中的索引
                val index = event.findPointerIndex(activePointerId)
                if (index < 0) return true

                val x = event.getX(index)
                val y = event.getY(index)

                // 若尚未判定为拖动，检查是否已滑出 touchSlop；滑出则取消按下反馈
                if (!gestureDragged) {
                    val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
                    if (hypot(x - downX, y - downY) > touchSlop) {
                        gestureDragged = true
                        cancelPressedFeedback()
                    }
                }

                val currentAngle = angleOf(x, y)
                var delta = currentAngle - gestureStartAngle

                // 修正 ±180 度跳变：跨越 -180/180 边界时补正一整圈
                if (delta > 180f) delta -= 360f
                if (delta < -180f) delta += 360f

                // 手指顺时针拖动 → delta 增大 → 圆盘顺时针旋转（跟手）
                rotationAngle = gestureStartRotation + delta
                // 记录角速度采样样本（时间戳 + 累计角度），供松手时估算速度
                recordVelocitySample()
                invalidate()
                return true
            }

            MotionEvent.ACTION_POINTER_UP -> {
                // 仅当抬起的是当前跟踪手指时才触发松手处理
                if (event.getPointerId(event.actionIndex) == activePointerId) {
                    val index = event.actionIndex
                    val upX = event.getX(index)
                    val upY = event.getY(index)
                    activePointerId = INVALID_POINTER_ID
                    // 先松开按下反馈，再判定 tap 并播放，保持按钮“松开弹起”手感
                    releasePressedFeedback()
                    handleTapIfAny(event.eventTime, upX, upY)
                    endGesture()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val upX = event.getX(0)
                val upY = event.getY(0)
                activePointerId = INVALID_POINTER_ID
                // 先松开按下反馈，再判定 tap 并播放，保持按钮“松开弹起”手感
                releasePressedFeedback()
                handleTapIfAny(event.eventTime, upX, upY)
                endGesture()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                activePointerId = INVALID_POINTER_ID
                cancelPressedFeedback()
                endGesture()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /**
     * 计算某点相对圆心在屏幕坐标系下的角度（度）。
     * 屏幕坐标 Y 轴向下，atan2(y-cy, x-cx) 返回的角度以逆时针为正，
     * 但这里返回的是「数学角度」的原始值；配合 canvas.rotate 的正向
     * 顺时针约定，最终可实现跟手方向（推导见注释）。
     *
     * 实际上：手指从 12 点顺时针滑到 3 点：
     *   12 点：(x-cx, y-cy) = (0, -r) → atan2(-r, 0) = -90°
     *   3 点： (r, 0)            → atan2(0, r)  = 0°
     *   delta = 0 - (-90) = +90°，与手指顺时针一致，圆盘顺时针转 90°。
     */
    private fun angleOf(x: Float, y: Float): Float {
        return Math.toDegrees(atan2((y - centerY).toDouble(), (x - centerX).toDouble())).toFloat()
    }

    /**
     * 记录一次移动样本（时间戳 + 累计旋转角），供松手时估算角速度。
     * 保留最近 FLING_SAMPLE_COUNT 个样本，缓冲区满后整体左移腾出末尾写入最新。
     */
    private fun recordVelocitySample() {
        val now = SystemClock.uptimeMillis()
        val angle = rotationAngle
        if (sampleCount < FLING_SAMPLE_COUNT) {
            // 缓冲区未满：顺序追加
            sampleTimes[sampleCount] = now
            sampleAngles[sampleCount] = angle
            sampleCount++
        } else {
            // 缓冲区满：整体左移腾出末尾，写入最新样本（保留最近 3 个）
            for (i in 0 until FLING_SAMPLE_COUNT - 1) {
                sampleTimes[i] = sampleTimes[i + 1]
                sampleAngles[i] = sampleAngles[i + 1]
            }
            sampleTimes[FLING_SAMPLE_COUNT - 1] = now
            sampleAngles[FLING_SAMPLE_COUNT - 1] = angle
        }
    }

    /** 清空角速度采样，手指按下 / 切换跟踪手指时调用 */
    private fun resetVelocitySamples() {
        sampleTimes.fill(0L)
        sampleAngles.fill(0f)
        sampleCount = 0
    }

    /**
     * 手指抬起（或系统取消）时统一处理松手：
     * 根据松手瞬间的角速度决定是直接吸附，还是先进入惯性滚动再吸附。
     */
    private fun endGesture() {
        val velocity = computeReleaseVelocity()

        if (Math.abs(velocity) < FLING_MIN_VELOCITY) {
            // 慢速松手：直接吸附（与原有行为一致）
            snapToNearest()
        } else {
            // 快速一滑：进入惯性滚动，自然减速结束后再吸附
            startFling(velocity)
        }
    }

    /**
     * 判定本次手势是否为 tap（点击）并在满足条件时播放对应和弦。
     *
     * 条件：按下到抬起时长 < TAP_MAX_DURATION_MS 且按下-抬起位移 <= touchSlop。
     * 拖动时位移大、时长长，自然不满足条件，因此不影响既有拖动/惯性/吸附逻辑。
     */
    private fun handleTapIfAny(eventTime: Long, upX: Float, upY: Float) {
        val duration = eventTime - downTime
        if (duration > TAP_MAX_DURATION_MS) return

        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        if (hypot(upX - downX, upY - downY) > touchSlop) return

        playChordAt(upX, upY)
    }

    /**
     * 点击和弦命中的完整信息。
     */
    private data class ChordHit(
        val soundId: Int,
        val k: Int,
        val isMinor: Boolean,
        val innerR: Float,
        val outerR: Float
    )

    /**
     * 点击圆盘播放对应和弦（单次）。
     * 根据点击位置相对圆盘（考虑旋转角）的调位与半径分带决定播放大调还是小调。
     * 按下反馈由 onTouchEvent 在 ACTION_DOWN 时处理，这里只负责发声。
     */
    private fun playChordAt(x: Float, y: Float) {
        val pool = soundPool ?: return
        val hit = chordInfoAt(x, y) ?: return

        val vol = timbreVolume()
        // 若该和弦正在播放，先停止再播放，获得干净的重触发
        pool.stop(hit.soundId)
        pool.play(hit.soundId, vol, vol, 1, 0, 1f)
    }

    /**
     * 计算点击位置对应的和弦信息（按当前音色 currentTimbre）。
     *
     * @return 对应的 ChordHit；点击落在中央空心区或圆盘之外、或资源尚未加载完成时返回 null。
     */
    private fun chordInfoAt(x: Float, y: Float): ChordHit? {
        if (diameter <= 0f) return null

        val dx = x - centerX
        val dy = y - centerY
        val r = hypot(dx, dy)

        // 半径分带（d=diameter）：
        //   [0.19d, 0.34d) → 内圈小调；[0.34d, 0.52d] → 外圈大调；其余不播放
        val minorInnerR = diameter * CHORD_MINOR_INNER_RATIO
        val minorOuterR = diameter * CHORD_MINOR_OUTER_RATIO
        val majorOuterR = diameter * CHORD_MAJOR_OUTER_RATIO
        if (r < minorInnerR || r > majorOuterR) return null  // 中央空心区或超出圆盘

        val isMinor = r < minorOuterR
        val innerR = if (isMinor) minorInnerR else minorOuterR
        val outerR = if (isMinor) minorOuterR else majorOuterR

        // 调位索引：点击点映射到最近的 30 度扇区
        val k = slotIndexAt(x, y)
        // 按当前音色（currentTimbre）取对应套的 soundId
        val soundId = if (isMinor) minorSoundIds[currentTimbre][k] else majorSoundIds[currentTimbre][k]

        // 加载完成前不播放（load 是异步的），soundId 0 表示加载失败
        if (soundId == 0 || !loadedSoundIds.contains(soundId)) return null
        return ChordHit(soundId, k, isMinor, innerR, outerR)
    }

    /**
     * 计算点击位置对应的和弦 soundId（按当前音色 currentTimbre）。
     *
     * @return 对应的 soundId；点击落在中央空心区或圆盘之外、或资源尚未加载完成时返回 null。
     */
    private fun chordSoundIdAt(x: Float, y: Float): Int? {
        return chordInfoAt(x, y)?.soundId
    }

    /**
     * 计算指定屏幕坐标所在扇区的视觉反馈信息（仅几何，不检查音频是否加载完成）。
     */
    private fun computePressedSector(x: Float, y: Float): ChordHit? {
        if (diameter <= 0f) return null

        val dx = x - centerX
        val dy = y - centerY
        val r = hypot(dx, dy)

        // 点击判定仍沿用原有环带；视觉反馈使用实际色块边界（略内缩，避免溢出到分隔线）
        val minorInnerR = diameter * CHORD_MINOR_INNER_RATIO
        val minorOuterR = diameter * CHORD_MINOR_OUTER_RATIO
        val majorOuterR = diameter * CHORD_MAJOR_OUTER_RATIO
        if (r < minorInnerR || r > majorOuterR) return null

        val isMinor = r < minorOuterR
        val k = slotIndexAt(x, y)

        // 视觉半径：对齐素材中实际色块（1471px 图中约 257-735px，即 0.175d-0.50d），再略内缩 1-2%
        val visualInner = if (isMinor) diameter * VISUAL_MINOR_INNER_RATIO else diameter * VISUAL_MAJOR_INNER_RATIO
        val visualOuter = if (isMinor) diameter * VISUAL_MINOR_OUTER_RATIO else diameter * VISUAL_MAJOR_OUTER_RATIO
        return ChordHit(0, k, isMinor, visualInner, visualOuter)
    }

    /**
     * 在 ACTION_DOWN / POINTER_DOWN 时设置并显示按下反馈：
     * 扇区立即变暗（按钮按下感）+ 从点击点扩散波纹（手指遮挡扇区时也可见）。
     */
    private fun setPressedSector(x: Float, y: Float) {
        val hit = computePressedSector(x, y)
        if (hit == null) {
            pressedK = -1
            return
        }

        pressedK = hit.k
        pressedIsMinor = hit.isMinor
        pressedInnerR = hit.innerR
        pressedOuterR = hit.outerR

        // 扇区变暗动画（按下），从当前透明度过渡到按下深度
        pressAnimator?.cancel()
        pressAnimator = ValueAnimator.ofFloat(pressedAlpha, PRESSED_MAX_ALPHA).apply {
            duration = PRESSED_DOWN_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                pressedAlpha = animator.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /**
     * 手指抬起（tap 判定前）触发松开弹起：
     * 扇区快速淡出恢复 + 短暂白色闪烁（手指移开后能看见弹起）。
     */
    private fun releasePressedFeedback() {
        if (pressedK < 0) return
        // 闪烁层独立缓存扇区几何，按下层淡出互不干扰
        flashK = pressedK
        flashIsMinor = pressedIsMinor
        flashInnerR = pressedInnerR
        flashOuterR = pressedOuterR

        pressAnimator?.cancel()
        pressAnimator = ValueAnimator.ofFloat(pressedAlpha, 0f).apply {
            duration = PRESSED_UP_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                pressedAlpha = animator.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    pressedK = -1
                }
            })
            start()
        }

        // 松手白色闪烁渐隐
        flashAnimator?.cancel()
        flashAnimator = ValueAnimator.ofFloat(FLASH_MAX_ALPHA, 0f).apply {
            duration = FLASH_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                flashAlpha = animator.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    flashAlpha = 0f
                    flashK = -1
                }
            })
            start()
        }
    }

    /**
     * 手指滑出 touchSlop 或手势取消时，快速取消按下反馈。
     */
    private fun cancelPressedFeedback() {
        if (pressedK < 0) return
        pressAnimator?.cancel()
        pressAnimator = ValueAnimator.ofFloat(pressedAlpha, 0f).apply {
            duration = PRESSED_CANCEL_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                pressedAlpha = animator.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    pressedK = -1
                }
            })
            start()
        }
    }

    /**
     * 绘制按下反馈（世界坐标，角度显式叠加 rotationAngle，与 slotIndexAt 判定完全对称）：
     * 1) 按下扇区变暗 2) 松手白色闪烁
     */
    private fun drawPressedFeedback(canvas: Canvas) {
        if (pressedAlpha > 0f && pressedK >= 0) {
            drawSectorOverlay(canvas, pressedK, pressedInnerR, pressedOuterR, pressedAlpha, pressPaint)
        }
        if (flashAlpha > 0f && flashK >= 0) {
            drawSectorOverlay(canvas, flashK, flashInnerR, flashOuterR, flashAlpha, flashPaint)
        }
    }

    /**
     * 绘制环形扇区叠加层（世界坐标）。
     *
     * @param k 调位索引（扇区中心屏幕时钟角 = 30k + rotationAngle）
     * @param innerR/outerR 视觉环带半径
     * @param alpha 叠加透明度（0..1）
     */
    private fun drawSectorOverlay(canvas: Canvas, k: Int, innerR: Float, outerR: Float, alpha: Float, paint: Paint) {
        if (diameter <= 0f || innerR <= 0f || outerR <= innerR) return
        // drawArc 角度 0°=3点、顺时针；时钟角转 drawArc 角 = 时钟 - 90
        val startAngle = k * KEY_SLOT_DEGREES + rotationAngle - KEY_SLOT_DEGREES / 2 - 90f + PRESSED_ANGLE_INSET
        val sweep = KEY_SLOT_DEGREES - 2 * PRESSED_ANGLE_INSET
        val endAngle = startAngle + sweep

        val outerRect = RectF(
            centerX - outerR, centerY - outerR,
            centerX + outerR, centerY + outerR
        )
        val innerRect = RectF(
            centerX - innerR, centerY - innerR,
            centerX + innerR, centerY + innerR
        )

        val startRad = Math.toRadians(startAngle.toDouble())
        val endRad = Math.toRadians(endAngle.toDouble())

        val path = Path()
        path.moveTo(
            (centerX + outerR * cos(startRad)).toFloat(),
            (centerY + outerR * sin(startRad)).toFloat()
        )
        path.arcTo(outerRect, startAngle, sweep)      // 外弧：顺时针
        path.lineTo(
            (centerX + innerR * cos(endRad)).toFloat(),
            (centerY + innerR * sin(endRad)).toFloat()
        )
        path.arcTo(innerRect, endAngle, -sweep)       // 内弧：逆时针回起点
        path.close()

        paint.alpha = (alpha * 255).toInt()
        canvas.drawPath(path, paint)
    }

    /**
     * 当前音色的播放音量。
     * 钢琴、木吉他 1.0；电吉他 0.35（用户反馈电吉他音量过大，调低）。
     */
    private fun timbreVolume(): Float {
        return if (currentTimbre == EG_TIMBRE_INDEX) EG_TIMBRE_VOLUME else 1f
    }

    /**
     * 切换音色（供外部按钮调用）。
     *
     * @param index 音色索引：0=钢琴、1=木吉他、2=电吉他；越界（<0 或 >=3）忽略。
     * 切换只修改 currentTimbre，不重新加载资源。
     */
    fun setTimbre(index: Int) {
        if (index in 0 until TIMBRE_COUNT) {
            currentTimbre = index
        }
    }

    /**
     * 计算点击点对应的调位索引 k（0..11）。
     * 屏幕时钟角 → 减去旋转角得圆盘本地角 → 映射到最近的 30 度扇区（色块中心在 30k 度）。
     */
    private fun slotIndexAt(x: Float, y: Float): Int {
        val dx = x - centerX
        val dy = y - centerY

        // 屏幕时钟角（度）：0=12点、顺时针。atan2(dx, -dy) 使 12 点方向返回 0
        val clock = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat()
        val clockNorm = ((clock % 360f) + 360f) % 360f

        // 圆盘本地角 = 屏幕时钟角 - 旋转角（旋转角正=顺时针）
        val discAngle = ((clockNorm - rotationAngle) % 360f + 360f) % 360f

        // 色块中心在 30k 度，加 15 度偏移后取整即得最近扇区索引
        return ((discAngle + 15f).toInt() % 360) / 30
    }

    /**
     * 用松手前最近两个移动样本估算角速度（度/秒）。
     * 若样本不足（从未移动）或松手时刻距最后一次移动已停顿超过阈值，返回 0 视为慢速。
     */
    private fun computeReleaseVelocity(): Float {
        val now = SystemClock.uptimeMillis()
        // 样本不足，或松手前已停顿超过阈值（手指几乎静止）→ 慢速
        if (sampleCount < 2 || now - sampleTimes[sampleCount - 1] > VELOCITY_SAMPLE_MAX_GAP_MS) {
            return 0f
        }
        // 用最近两个样本（队列末尾两个）估算
        val dt = sampleTimes[sampleCount - 1] - sampleTimes[sampleCount - 2]
        if (dt <= 0L) return 0f
        // 速度（度/秒）= 角度差 / 时间差（ms）× 1000
        return (sampleAngles[sampleCount - 1] - sampleAngles[sampleCount - 2]) / dt * 1000f
    }

    /**
     * 启动惯性滚动（fling）。
     *
     * 惯性衰减模型：每帧 rotationAngle += velocity*dt，随后 velocity *= friction^(dt*60)。
     * friction 为 60fps 基准下的每帧摩擦系数，用指数换算成帧率无关的衰减，
     * 使不同刷新率设备手感一致。初速约 2000 度/秒时可滑约 2~3 圈。
     */
    private fun startFling(initialVelocity: Float) {
        stopFling()
        flingVelocity = initialVelocity
        lastFrameTime = SystemClock.uptimeMillis()
        val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                onFlingFrame(frameTimeNanos)
            }
        }
        flingCallback = callback
        Choreographer.getInstance().postFrameCallback(callback)
    }

    /** 惯性滚动的单帧更新：推进角度并按指数衰减速度，速度低到阈值后转入吸附 */
    private fun onFlingFrame(frameTimeNanos: Long) {
        val nowMs = frameTimeNanos / 1_000_000L
        // 帧间隔（秒），至少 1ms，避免除零或异常大步进
        val dt = (nowMs - lastFrameTime).coerceAtLeast(1L) / 1000f
        lastFrameTime = nowMs

        // 速度推进角度（度/秒 × 秒 = 度）
        rotationAngle += flingVelocity * dt

        // 指数衰减：velocity *= friction^(dt*60)，帧率无关
        val frameCount = dt * 60f
        flingVelocity *= Math.pow(FLING_FRICTION.toDouble(), frameCount.toDouble()).toFloat()

        invalidate()

        if (Math.abs(flingVelocity) < FLING_STOP_VELOCITY) {
            // 速度已很低，停止惯性，平滑吸附到最近 30 度整数倍
            stopFling()
            snapToNearest()
        } else {
            // 继续下一帧
            flingCallback?.let { Choreographer.getInstance().postFrameCallback(it) }
        }
    }

    /** 停止惯性滚动并移除帧回调 */
    private fun stopFling() {
        flingCallback?.let { Choreographer.getInstance().removeFrameCallback(it) }
        flingCallback = null
        flingVelocity = 0f
    }

    /**
     * 吸附到最近的 30 度整数倍（12 个调位）。
     * 若已足够接近（< 0.5 度）直接赋值；否则用短促的减速动画平滑过渡。
     */
    private fun snapToNearest() {
        val target = Math.round(rotationAngle / 30.0).toFloat() * 30f

        // 接近目标时直接落位，避免无意义动画
        if (Math.abs(target - rotationAngle) < 0.5f) {
            rotationAngle = target
            invalidate()
            return
        }

        // 取消旧动画，创建新吸附动画
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofFloat(rotationAngle, target).apply {
            duration = SNAP_ANIM_DURATION
            interpolator = DecelerateInterpolator()
            addUpdateListener { animator ->
                rotationAngle = animator.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /**
     * 无障碍要求：触摸处理需调用 performClick，这里显式 override 以消除 lint 告警。
     */
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // 视图销毁时取消动画与惯性回调，避免泄漏与无效回调
        snapAnimator?.cancel()
        snapAnimator = null
        pressAnimator?.cancel()
        pressAnimator = null
        stopFling()
        // 释放 SoundPool 资源，避免音频资源泄漏
        soundPool?.release()
        soundPool = null
        loadedSoundIds.clear()
    }

    // ============ 状态保存与恢复 ============

    /**
     * 保存当前旋转角度，保证设备横竖屏切换等配置变更后角度不丢失。
     */
    override fun onSaveInstanceState(): Parcelable? {
        val superState = super.onSaveInstanceState()
        return SavedState(superState).apply {
            rotation = rotationAngle
        }
    }

    override fun onRestoreInstanceState(state: Parcelable?) {
        if (state !is SavedState) {
            super.onRestoreInstanceState(state)
            return
        }
        super.onRestoreInstanceState(state.superState)
        rotationAngle = state.rotation
        invalidate()
    }

    /**
     * 自定义 Parcelable，用于跨配置变更保存旋转角度。
     */
    private class SavedState : BaseSavedState {
        var rotation: Float = 0f

        constructor(superState: Parcelable?) : super(superState)

        constructor(source: Parcel) : super(source) {
            rotation = source.readFloat()
        }

        override fun writeToParcel(out: Parcel, flags: Int) {
            super.writeToParcel(out, flags)
            out.writeFloat(rotation)
        }

        companion object {
            @JvmField
            val CREATOR: Parcelable.Creator<SavedState> = object : Parcelable.Creator<SavedState> {
                override fun createFromParcel(source: Parcel): SavedState = SavedState(source)
                override fun newArray(size: Int): Array<SavedState?> = arrayOfNulls(size)
            }
        }
    }

    companion object {
        /** 无效指针 id 标记 */
        private const val INVALID_POINTER_ID = -1

    /** 吸附动画时长（毫秒） */
    private const val SNAP_ANIM_DURATION = 280L

    /** 扇区按下反馈：从 0 到按下最大透明度的过渡时长（毫秒） */
        private const val PRESSED_DOWN_DURATION_MS = 60L

    /** 扇区按下反馈：手指抬起后淡出时长（毫秒） */
        private const val PRESSED_UP_DURATION_MS = 120L

    /** 扇区按下反馈：拖动取消时快速淡出时长（毫秒） */
        private const val PRESSED_CANCEL_DURATION_MS = 80L

    /** 扇区按下反馈最大叠加透明度（0..1） */
        private const val PRESSED_MAX_ALPHA = 0.30f

    /** 扇区按下反馈两侧角度内缩量（度），避免覆盖白色分隔线 */
        private const val PRESSED_ANGLE_INSET = 0.0f

    /** 松手闪烁最大透明度（0..1）与时长（毫秒） */
    private const val FLASH_MAX_ALPHA = 0.30f
    private const val FLASH_DURATION_MS = 180L

        /** 角速度采样保留的样本数量（松手时用最近两个估算） */
        private const val FLING_SAMPLE_COUNT = 3

        /** 惯性滚动每帧摩擦系数（60fps 基准），速度每帧乘以该值做指数衰减 */
        private const val FLING_FRICTION = 0.965f

        /** 触发惯性滚动的最小松手角速度（度/秒），低于此值直接吸附 */
        private const val FLING_MIN_VELOCITY = 150f

        /** 惯性滚动停止的角速度阈值（度/秒），低于此值转入吸附 */
        private const val FLING_STOP_VELOCITY = 30f

        /** 角速度采样：松手时刻距最后一次移动样本超过此毫秒数视为已停顿（速度按 0 处理） */
        private const val VELOCITY_SAMPLE_MAX_GAP_MS = 120L

        /** tap（点击）判定：按下到抬起的最大时长（毫秒），超过视为拖动 */
        private const val TAP_MAX_DURATION_MS = 250L

        /** 音色套数：0=钢琴、1=木吉他、2=电吉他 */
        private const val TIMBRE_COUNT = 3

        /** 电吉他音色索引（用于音量特殊处理） */
        private const val EG_TIMBRE_INDEX = 2

        /** 电吉他播放音量（用户反馈电吉他过大，调低到 0.35） */
        private const val EG_TIMBRE_VOLUME = 0.85f

        /** 内圈小调点击带内边界半径比（中央空心区外缘，0.19d） */
        private const val CHORD_MINOR_INNER_RATIO = 0.19f

        /** 内圈小调点击带外边界半径比（= 外圈大调内边界，0.34d） */
        private const val CHORD_MINOR_OUTER_RATIO = 0.34f

        /** 外圈大调点击带外边界半径比（0.52d） */
        private const val CHORD_MAJOR_OUTER_RATIO = 0.52f

        /** 内圈小调色块实际内边界半径比（素材原图约 257/1471 ≈ 0.175d，略内缩） */
        private const val VISUAL_MINOR_INNER_RATIO = 0.195f

        /** 内圈小调色块实际外边界半径比（略小于点击带 0.34d，避免溢出白色分隔） */
        private const val VISUAL_MINOR_OUTER_RATIO = 0.322f

        /** 外圈大调色块实际内边界半径比（略大于点击带 0.34d，对齐色块内沿） */
        private const val VISUAL_MAJOR_INNER_RATIO = 0.324f

        /** 外圈大调色块实际外边界半径比（素材原图约 735/1471 ≈ 0.50d，略内缩） */
        private const val VISUAL_MAJOR_OUTER_RATIO = 0.493f

        /** 中央 logo 边长与圆盘直径的比值：半径 0.135d 小于 frame 镂空窗
         *  (0.1836d) 与 circle 色块内缘（约 0.175d），与中央空心圈内的组2级数标记
         *  （半径 0.155~0.17d）仅轻微擦边，深色标记绘制在 logo 上层仍清晰可读 */
        private const val LOGO_DIAMETER_RATIO = 0.27f

        /** 中央 logo 相对圆心的水平左移量与直径的比值（logo 构图重心偏右，左移使视觉居中；
         *  左移后 logo 内容左缘 197+23.5≈220px（素材坐标）仍小于色块内缘 257px） */
        private const val LOGO_OFFSET_X_RATIO = 0.016f

        /**
         * 12 个外圈大调名，按时钟方向顺时针排列（k=0 为 12 点方向的 C 大调）。
         * 与五度圈色块的固定顺序一一对应。
         */
        private val KEY_NAMES = listOf(
            "C", "G", "D", "A", "E", "B", "F#", "Db", "Ab", "Eb", "Bb", "F"
        )

        /**
         * 12 个内圈小调名（关系小调），顺序与 KEY_NAMES 一一对应：
         * C 的关系小调是 Am，G→Em，D→Bm … 依次类推。
         */
        private val RELATIVE_MINOR_NAMES = listOf(
            "Am", "Em", "Bm", "F#m", "C#m", "G#m", "D#m", "Bbm", "Fm", "Cm", "Gm", "Dm"
        )

        /** 相邻调位夹角（度），12 个调位均匀分布 360 度 */
        private const val KEY_SLOT_DEGREES = 30f

        /** 外圈大调名文字带中心半径与直径的比值（对应素材原图 605/1471 ≈ 0.4114） */
        private const val KEY_OUTER_RADIUS_RATIO = 0.4114f

        /** 内圈小调名文字带中心半径与直径的比值（对应素材原图 390/1471 ≈ 0.2651） */
        private const val KEY_INNER_RADIUS_RATIO = 0.2651f

        /** 外圈大调名文字字号与直径的比值（大调名突出，字号较大） */
        private const val KEY_OUTER_TEXT_RATIO = 0.10f

        /** 内圈小调名文字字号与直径的比值（小调名略弱，字号较小） */
        private const val KEY_INNER_TEXT_RATIO = 0.064f

        /** 阴影偏移量与直径的比值 */
        private const val KEY_SHADOW_OFFSET_RATIO = 0.006f

        /**
         * 级数标记数据：固定于框架层、不随圆盘旋转的罗马数字级数。
         *
         * @param text 标记文字
         * @param clockAngle 时钟方向角度（度），0=12 点、顺时针递增（固定值，不叠加旋转角）
         * @param radiusRatio 标记所在半径与直径的比值
         * @param textSizeRatio 字号与直径的比值
         */
        private data class DegreeMarker(
            val text: String,
            val clockAngle: Float,
            val radiusRatio: Float,
            val textSizeRatio: Float
        )

        /**
         * 7 个级数标记，固定于框架层。
         * 组1（外圈大调级数，画在圆盘边框外侧/上方，r=0.52 超出素材半径 0.5）：
         *   I / V / IV；
         * 组2（小写级数，画在中央空心圈内、对应关系小调下方）：
         *   vi=Am 下方（12 点）、iii=Em 下方（1 点）、vii=Bm 左下（2 点）、ii=Dm 下方（11 点）
         */
        private val DEGREE_MARKERS = listOf(
            // 组1：外圈大调级数（圆盘边框上方）
            DegreeMarker("I", 0f, 0.52f, 0.055f),
            DegreeMarker("V", 30f, 0.52f, 0.05f),
            DegreeMarker("IV", 330f, 0.52f, 0.05f),
            // 组2：小写级数（中央空心圈）
            DegreeMarker("vi", 0f, 0.17f, 0.04f),
            DegreeMarker("iii", 30f, 0.17f, 0.04f),
            DegreeMarker("vii", 60f, 0.155f, 0.04f),
            DegreeMarker("ii", 330f, 0.17f, 0.04f)
        )
    }
}
