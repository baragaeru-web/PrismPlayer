package com.prism.player.visualizer.renderers

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import com.prism.player.visualizer.AudioFrame
import com.prism.player.visualizer.Renderer
import com.prism.player.visualizer.Style
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 万華鏡。1枚の「種」の模様を扇形にクリップし、回転+鏡映で count 枚に複製する。
 * variant: 0=花弁 1=波形 2=結晶 3=光粒 4=輪舞
 */
class KaleidoscopeRenderer(style: Style) : Renderer(style) {

    private val segments get() = style.count.coerceIn(3, 48)
    private val wedge = Path()
    private val tmp = Path()
    private val oval = RectF()
    private var rot = 0f
    private var seedRot = 0f

    override fun onResize() {
        val a = TAU / segments
        val far = hypot(w, h)
        wedge.reset()
        wedge.moveTo(cx, cy)
        // 扇形を細かい多角形で作る(大きな角度でも画面の角まで覆う)
        val steps = 8
        for (i in 0..steps) {
            val t = a * i / steps
            wedge.lineTo(cx + cos(t) * far, cy + sin(t) * far)
        }
        wedge.close()
    }

    override fun draw(c: Canvas, a: AudioFrame) {
        val n = segments
        val seg = TAU / n
        val segDeg = 360f / n
        rot += dt * 0.25f * style.speed * (0.4f + a.level * 1.5f)
        seedRot += dt * 0.6f * style.speed
        val rotDeg = Math.toDegrees(rot.toDouble()).toFloat()

        for (i in 0 until n) {
            val odd = style.mirror && i % 2 == 1
            c.save()
            c.rotate(rotDeg + (if (odd) i + 1 else i) * segDeg, cx, cy)
            if (odd) c.scale(1f, -1f, cx, cy)
            c.clipPath(wedge)
            when (v) {
                0 -> petals(c, a, seg)
                1 -> waves(c, a, seg)
                2 -> crystals(c, a, seg)
                3 -> orbs(c, a, seg)
                else -> rings(c, a, seg)
            }
            c.restore()
        }
        // 中心のきらめき
        dot(c, cx, cy, r * (0.03f + a.beat * 0.05f), col(0.5f, 200))
    }

    /** 花弁:周波数ごとの楕円が扇の中で揺れる */
    private fun petals(c: Canvas, a: AudioFrame, seg: Float) {
        val count = 18
        for (k in 0 until count) {
            val b = a.band(k, count)
            val rr = r * (0.08f + k / count.toFloat() * 1.05f) * (0.9f + a.bass * 0.25f)
            val ang = seg * (0.5f + 0.38f * sin(seedRot + k * 0.6f))
            val x = cx + cos(ang) * rr
            val y = cy + sin(ang) * rr
            val size = r * (0.025f + b * 0.11f)
            c.save()
            c.rotate(Math.toDegrees((ang + seedRot).toDouble()).toFloat(), x, y)
            oval.set(x - size * 1.8f, y - size * 0.7f, x + size * 1.8f, y + size * 0.7f)
            fill.color = col(k / count.toFloat(), (120 + b * 135).toInt())
            c.drawOval(oval, fill)
            c.restore()
        }
    }

    /** 波形:波形を放射方向に這わせる */
    private fun waves(c: Canvas, a: AudioFrame, seg: Float) {
        for (layer in 0 until 3) {
            tmp.reset()
            val pts = 64
            for (k in 0 until pts) {
                val t = k / (pts - 1f)
                val rr = r * 1.2f * t
                val ang = seg * (0.25f + 0.25f * layer) + a.waveAt(k + layer * 20, pts + 40) * seg * (0.6f + a.bass)
                val x = cx + cos(ang) * rr
                val y = cy + sin(ang) * rr
                if (k == 0) tmp.moveTo(x, y) else tmp.lineTo(x, y)
            }
            glowPath(c, tmp, col(layer / 3f + a.treble * 0.3f), r * (0.006f + a.level * 0.01f))
        }
    }

    /** 結晶:三角形の破片 */
    private fun crystals(c: Canvas, a: AudioFrame, seg: Float) {
        val count = 12
        for (k in 0 until count) {
            val b = a.band(k * 5 % 60, 60)
            val rr = r * (0.12f + k / count.toFloat())
            val ang = seg * (0.15f + 0.7f * ((k * 0.618f + seedRot * 0.05f) % 1f))
            val x = cx + cos(ang) * rr
            val y = cy + sin(ang) * rr
            polygon(tmp, x, y, r * (0.03f + b * 0.12f), 3, seedRot * (if (k % 2 == 0) 1 else -1) + k)
            fill.color = col(k / count.toFloat(), (70 + b * 150).toInt())
            c.drawPath(tmp, fill)
            stroke.color = col(k / count.toFloat() + 0.2f)
            stroke.strokeWidth = r * 0.004f
            c.drawPath(tmp, stroke)
        }
    }

    /** 光粒:扇の中を巡る光の玉 */
    private fun orbs(c: Canvas, a: AudioFrame, seg: Float) {
        val count = 22
        for (k in 0 until count) {
            val b = a.band(k * 3 % 64, 64)
            val fr = (k * 0.618f + time * 0.04f * style.speed * (1 + a.level)) % 1f
            val rr = r * 1.15f * fr
            val ang = seg * (0.5f + 0.45f * sin(time * 0.7f + k * 1.3f))
            val x = cx + cos(ang) * rr
            val y = cy + sin(ang) * rr
            val size = r * (0.01f + b * 0.05f) * (0.6f + fr)
            dot(c, x, y, size * 2.2f, col(fr, 40))
            dot(c, x, y, size, col(fr, 230))
        }
    }

    /** 輪舞:同心円の弧(扇で切ると模様になる) */
    private fun rings(c: Canvas, a: AudioFrame, seg: Float) {
        val count = 10
        for (k in 0 until count) {
            val b = a.band(k * 6, 64)
            val ox = cx + cos(seg * 0.5f) * r * 0.35f * sin(seedRot * 0.5f + k)
            val oy = cy + sin(seg * 0.5f) * r * 0.35f * cos(seedRot * 0.4f + k)
            val rr = r * (k + 1) / count * (0.85f + a.bass * 0.3f)
            ring(c, ox, oy, rr, col(k / count.toFloat(), 220), r * (0.004f + b * 0.03f))
        }
    }
}
