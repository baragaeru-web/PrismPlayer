package com.prism.player.visualizer.renderers

import android.graphics.Canvas
import com.prism.player.visualizer.AudioFrame
import com.prism.player.visualizer.AudioFrame.Companion.WAVE
import com.prism.player.visualizer.Renderer
import com.prism.player.visualizer.Style
import kotlin.math.max
import kotlin.math.sin

/**
 * 波形(オシロスコープ系) 10種
 * 0=オシロ 1=ネオン 2=ミラー 3=残響ライン 4=塗り波
 * 5=円形波 6=三重波 7=ドット波 8=リボン 9=XYスコープ
 */
class WaveRenderer(style: Style) : Renderer(style) {

    private val hist = Array(10) { FloatArray(96) }
    private var head = 0

    override fun draw(c: Canvas, a: AudioFrame) {
        val amp = h * 0.28f * (0.7f + a.level * 0.6f)
        when (v) {
            0 -> { wavePath(a, cy, amp, 128); glowPath(c, path, col(0.3f), max(2f, r * 0.006f)) }
            1 -> {
                wavePath(a, cy, amp * 1.2f, 96)
                stroke.color = col(a.level); stroke.strokeWidth = r * 0.05f; stroke.alpha = 40; c.drawPath(path, stroke)
                glowPath(c, path, col(a.level + 0.1f), r * 0.012f)
            }
            2 -> {
                wavePath(a, cy, amp, 128); glowPath(c, path, col(0f), r * 0.006f)
                wavePath(a, cy, -amp, 128); glowPath(c, path, col(0.5f), r * 0.006f)
            }
            3 -> history(c, a, amp)
            4 -> filled(c, a, amp)
            5 -> circular(c, a)
            6 -> for (k in 0 until 3) {
                wavePath(a, cy + (k - 1) * h * 0.18f, amp * (0.6f + k * 0.2f), 96, shift = k * 40)
                glowPath(c, path, col(k / 3f), r * 0.006f)
            }
            7 -> {
                val cnt = 96
                for (i in 0 until cnt) {
                    val x = i * w / (cnt - 1)
                    val y = cy + a.waveAt(i, cnt) * amp
                    dot(c, x, y, r * (0.006f + a.band(i % 64, 64) * 0.02f), col(i / cnt.toFloat()))
                }
            }
            8 -> ribbon(c, a, amp)
            else -> xy(c, a)
        }
    }

    private fun wavePath(a: AudioFrame, baseY: Float, amp: Float, pts: Int, shift: Int = 0) {
        path.reset()
        for (i in 0 until pts) {
            val x = i * w / (pts - 1)
            val y = baseY + a.waveAt((i + shift) % pts, pts) * amp
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
    }

    private fun history(c: Canvas, a: AudioFrame, amp: Float) {
        head = (head + 1) % hist.size
        val cur = hist[head]
        for (i in cur.indices) cur[i] = a.waveAt(i, cur.size)
        for (k in hist.indices) {
            val age = k
            val row = hist[(head - k + hist.size) % hist.size]
            val y0 = cy - age * h * 0.035f
            val scale = 1f - age * 0.07f
            path.reset()
            for (i in row.indices) {
                val x = cx + (i / (row.size - 1f) - 0.5f) * w * scale
                val y = y0 + row[i] * amp * scale
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            stroke.color = col(age / 10f, 255 - age * 22)
            stroke.strokeWidth = max(1.5f, r * 0.006f * scale)
            c.drawPath(path, stroke)
        }
    }

    private fun filled(c: Canvas, a: AudioFrame, amp: Float) {
        path.reset()
        path.moveTo(0f, cy)
        val pts = 96
        for (i in 0 until pts) path.lineTo(i * w / (pts - 1), cy - kotlin.math.abs(a.waveAt(i, pts)) * amp * 1.4f)
        for (i in pts - 1 downTo 0) path.lineTo(i * w / (pts - 1), cy + kotlin.math.abs(a.waveAt(i, pts)) * amp * 1.4f)
        path.close()
        fill.color = col(0.2f, 150)
        c.drawPath(path, fill)
        stroke.color = col(0.4f); stroke.strokeWidth = 2f
        c.drawPath(path, stroke)
    }

    private fun circular(c: Canvas, a: AudioFrame) {
        for (layer in 0 until 3) {
            path.reset()
            val pts = 128
            val base = r * (0.35f + layer * 0.15f + a.bass * 0.1f)
            for (i in 0..pts) {
                val ang = i * TAU / pts + time * 0.2f * (layer + 1)
                val rr = base + a.waveAt((i + layer * 30) % pts, pts) * r * 0.2f
                if (i == 0) path.moveTo(px(ang, rr), py(ang, rr)) else path.lineTo(px(ang, rr), py(ang, rr))
            }
            glowPath(c, path, col(layer / 3f), r * 0.006f)
        }
    }

    private fun ribbon(c: Canvas, a: AudioFrame, amp: Float) {
        path.reset()
        val pts = 96
        for (i in 0 until pts) {
            val x = i * w / (pts - 1)
            val y = cy + a.waveAt(i, pts) * amp + sin(i * 0.1f + time * 2) * h * 0.05f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        for (i in pts - 1 downTo 0) {
            val x = i * w / (pts - 1)
            val y = cy + a.waveAt(i, pts) * amp * 0.5f + sin(i * 0.1f + time * 2 + 1f) * h * 0.08f + h * 0.04f
            path.lineTo(x, y)
        }
        path.close()
        fill.color = col(0.6f, 140)
        c.drawPath(path, fill)
        glowPath(c, path, col(0.7f), 2f)
    }

    private fun xy(c: Canvas, a: AudioFrame) {
        path.reset()
        val lag = WAVE / 4
        val s = r * 0.85f
        for (i in 0 until WAVE - lag) {
            val x = cx + a.wave[i] * s
            val y = cy + a.wave[i + lag] * s
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        glowPath(c, path, col(a.level * 0.5f), max(1.5f, r * 0.004f))
    }
}
