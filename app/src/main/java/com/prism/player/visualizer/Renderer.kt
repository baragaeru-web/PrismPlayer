package com.prism.player.visualizer

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** プリセットごとの見た目パラメーター */
data class Style(
    val variant: Int = 0,
    val palette: Palette = Palette.RAINBOW,
    /** 分割数・本数など(レンダラーごとに意味が違う) */
    val count: Int = 0,
    /** 回転・色の流れる速さ */
    val speed: Float = 1f,
    /** 残像の強さ 0(なし)..0.97(長い) */
    val trail: Float = 0f,
    /** 加算合成で光らせる */
    val additive: Boolean = false,
    /** 鏡像にする(万華鏡など) */
    val mirror: Boolean = true,
)

/**
 * すべてのビジュアライザーの基底クラス。
 * draw は毎フレーム、オフスクリーンのキャンバスに対して呼ばれる。
 */
abstract class Renderer(val style: Style) {

    protected val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    protected val path = Path()
    private val addMode = PorterDuffXfermode(PorterDuff.Mode.ADD)

    protected var w = 0f
    protected var h = 0f
    protected var cx = 0f
    protected var cy = 0f
    /** 画面の短辺の半分 */
    protected var r = 0f
    protected var time = 0f
    protected var dt = 0.016f
    /** 色をゆっくり流すためのオフセット */
    protected var hue = 0f

    protected val pal: Palette get() = style.palette
    protected val v: Int get() = style.variant

    fun render(c: Canvas, width: Int, height: Int, a: AudioFrame, t: Float, delta: Float) {
        if (width.toFloat() != w || height.toFloat() != h) {
            w = width.toFloat(); h = height.toFloat()
            cx = w / 2f; cy = h / 2f; r = min(w, h) / 2f
            onResize()
        }
        time = t
        dt = delta
        hue += delta * 0.05f * style.speed * (0.5f + a.level)
        val xf = if (style.additive) addMode else null
        stroke.xfermode = xf
        fill.xfermode = xf
        draw(c, a)
    }

    protected open fun onResize() {}

    protected abstract fun draw(c: Canvas, a: AudioFrame)

    // ---------------------------------------------------------------- ヘルパー

    protected fun col(t: Float, alpha: Int = 255) = pal.color(t + hue, alpha)

    protected fun px(angle: Float, radius: Float) = cx + cos(angle) * radius
    protected fun py(angle: Float, radius: Float) = cy + sin(angle) * radius

    /** 光るような線(太く薄い線 + 細く明るい線) */
    protected fun glowPath(c: Canvas, p: Path, color: Int, width: Float) {
        stroke.color = color
        stroke.alpha = 60
        stroke.strokeWidth = width * 3.5f
        c.drawPath(p, stroke)
        stroke.alpha = 255
        stroke.strokeWidth = width
        c.drawPath(p, stroke)
    }

    protected fun line(c: Canvas, x0: Float, y0: Float, x1: Float, y1: Float, color: Int, width: Float) {
        stroke.color = color
        stroke.strokeWidth = width
        c.drawLine(x0, y0, x1, y1, stroke)
    }

    protected fun dot(c: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        fill.color = color
        c.drawCircle(x, y, radius, fill)
    }

    protected fun ring(c: Canvas, x: Float, y: Float, radius: Float, color: Int, width: Float) {
        stroke.color = color
        stroke.strokeWidth = width
        c.drawCircle(x, y, radius, stroke)
    }

    /** 正 n 角形のパス */
    protected fun polygon(p: Path, x: Float, y: Float, radius: Float, n: Int, rot: Float) {
        p.reset()
        for (i in 0..n) {
            val ang = rot + i * TAU / n
            val xx = x + cos(ang) * radius
            val yy = y + sin(ang) * radius
            if (i == 0) p.moveTo(xx, yy) else p.lineTo(xx, yy)
        }
        p.close()
    }

    companion object {
        const val TAU = (Math.PI * 2).toFloat()
        const val PI = Math.PI.toFloat()
    }
}

/** 粒子(パーティクル系で共用) */
class Particle {
    var x = 0f; var y = 0f
    var vx = 0f; var vy = 0f
    var life = 0f; var maxLife = 1f
    var size = 1f
    var hue = 0f
    var alive = false
    var a = 0f // 汎用(角度など)
    var b = 0f // 汎用(半径など)
}

class ParticlePool(size: Int) {
    val items = Array(size) { Particle() }
    private var cursor = 0
    fun spawn(): Particle {
        for (k in items.indices) {
            val p = items[(cursor + k) % items.size]
            if (!p.alive) { cursor = (cursor + k + 1) % items.size; p.alive = true; return p }
        }
        val p = items[cursor]; cursor = (cursor + 1) % items.size
        p.alive = true
        return p
    }
    inline fun forEachAlive(f: (Particle) -> Unit) { for (p in items) if (p.alive) f(p) }
}
