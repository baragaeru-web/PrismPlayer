package com.prism.player.visualizer.renderers

import android.graphics.Canvas
import android.graphics.Path
import android.graphics.RectF
import com.prism.player.visualizer.AudioFrame
import com.prism.player.visualizer.Renderer
import com.prism.player.visualizer.Style
import kotlin.math.max
import kotlin.math.min

/**
 * スペクトラム(棒グラフ系) 10種
 * 0=クラシック 1=ミラー 2=LEDドット 3=ピークキャップ 4=山脈
 * 5=ガラス柱 6=スペクトログラム 7=センター左右 8=立体 9=ライン
 */
class SpectrumRenderer(style: Style) : Renderer(style) {

    private val n get() = if (style.count > 0) style.count else 48
    private val rect = RectF()
    private val p2 = Path()
    private val history = Array(48) { FloatArray(40) }
    private var histHead = 0
    private var histTimer = 0f

    override fun draw(c: Canvas, a: AudioFrame) {
        when (v) {
            0 -> bars(c, a, reflect = false)
            1 -> mirror(c, a)
            2 -> leds(c, a)
            3 -> caps(c, a)
            4 -> mountain(c, a)
            5 -> bars(c, a, reflect = true)
            6 -> spectrogram(c, a)
            7 -> center(c, a)
            8 -> iso(c, a)
            else -> lineSpec(c, a)
        }
    }

    private fun barW() = w / n

    private fun bars(c: Canvas, a: AudioFrame, reflect: Boolean) {
        val base = if (reflect) h * 0.62f else h * 0.88f
        val bw = barW()
        for (i in 0 until n) {
            val b = a.band(i, n)
            val bh = b * h * (if (reflect) 0.5f else 0.7f) + 2f
            val x = i * bw
            rect.set(x + bw * 0.15f, base - bh, x + bw * 0.85f, base)
            fill.color = col(i / n.toFloat())
            c.drawRoundRect(rect, bw * 0.2f, bw * 0.2f, fill)
            if (reflect) {
                rect.set(x + bw * 0.15f, base + 4f, x + bw * 0.85f, base + 4f + bh * 0.45f)
                fill.color = col(i / n.toFloat(), 50)
                c.drawRect(rect, fill)
            }
        }
    }

    private fun mirror(c: Canvas, a: AudioFrame) {
        val bw = barW()
        for (i in 0 until n) {
            val b = a.band(i, n)
            val bh = b * h * 0.38f + 2f
            val x = i * bw
            rect.set(x + bw * 0.2f, cy - bh, x + bw * 0.8f, cy + bh)
            fill.color = col(i / n.toFloat() + a.beat * 0.1f)
            c.drawRoundRect(rect, bw * 0.3f, bw * 0.3f, fill)
        }
    }

    private fun leds(c: Canvas, a: AudioFrame) {
        val bw = barW()
        val rows = 24
        val cell = h * 0.7f / rows
        val base = h * 0.88f
        for (i in 0 until n) {
            val lit = (a.band(i, n) * rows).toInt()
            for (j in 0 until rows) {
                val y = base - (j + 1) * cell
                rect.set(i * bw + bw * 0.15f, y + cell * 0.15f, i * bw + bw * 0.85f, y + cell * 0.85f)
                fill.color = if (j < lit) col(j / rows.toFloat() * 0.6f) else col(j / rows.toFloat() * 0.6f, 22)
                c.drawRect(rect, fill)
            }
        }
    }

    private fun caps(c: Canvas, a: AudioFrame) {
        val bw = barW()
        val base = h * 0.88f
        for (i in 0 until n) {
            val idx = (i.toFloat() / n * 63).toInt()
            val bh = a.band(i, n) * h * 0.7f
            val ph = a.peaks[idx] * h * 0.7f
            rect.set(i * bw + bw * 0.12f, base - bh, i * bw + bw * 0.88f, base)
            fill.color = col(i / n.toFloat(), 190)
            c.drawRect(rect, fill)
            rect.set(i * bw + bw * 0.12f, base - ph - h * 0.012f, i * bw + bw * 0.88f, base - ph - h * 0.004f)
            fill.color = col(i / n.toFloat() + 0.5f)
            c.drawRect(rect, fill)
        }
    }

    private fun mountain(c: Canvas, a: AudioFrame) {
        for (layer in 2 downTo 0) {
            path.reset()
            path.moveTo(0f, h)
            val scale = 0.75f - layer * 0.18f
            var lx = 0f
            var ly = h - a.band(0, n) * h * scale
            path.lineTo(lx, ly)
            for (i in 1..n) {
                val x = i * w / n
                val y = h - a.band(min(i, n - 1), n) * h * scale - layer * h * 0.04f
                path.quadTo(lx, ly, (lx + x) / 2, (ly + y) / 2)
                lx = x; ly = y
            }
            path.lineTo(w, h)
            path.close()
            fill.color = col(layer * 0.25f, 90 + layer * 40)
            c.drawPath(path, fill)
        }
    }

    private fun spectrogram(c: Canvas, a: AudioFrame) {
        val cols = 40
        histTimer += dt
        if (histTimer > 0.04f) {
            histTimer = 0f
            histHead = (histHead + 1) % history.size
            for (i in 0 until cols) history[histHead][i] = a.band(i, cols)
        }
        val rows = history.size
        val cw = w / cols
        val ch = h / rows
        for (rIdx in 0 until rows) {
            val row = history[(histHead - rIdx + rows) % rows]
            val y = h - (rIdx + 1) * ch
            for (i in 0 until cols) {
                val value = row[i]
                if (value < 0.05f) continue
                rect.set(i * cw, y, (i + 1) * cw + 0.5f, y + ch + 0.5f)
                fill.color = col(value * 0.7f, (value * 255).toInt())
                c.drawRect(rect, fill)
            }
        }
    }

    private fun center(c: Canvas, a: AudioFrame) {
        val half = n / 2
        val bw = w / 2f / half
        for (i in 0 until half) {
            val b = a.band(i, half)
            val bh = b * h * 0.6f + 3f
            for (side in intArrayOf(-1, 1)) {
                val x = cx + side * (i + 0.5f) * bw
                rect.set(x - bw * 0.35f, h * 0.86f - bh, x + bw * 0.35f, h * 0.86f)
                fill.color = col(i / half.toFloat())
                c.drawRoundRect(rect, bw * 0.35f, bw * 0.35f, fill)
            }
        }
    }

    private fun iso(c: Canvas, a: AudioFrame) {
        val bw = w * 0.85f / n
        val depth = bw * 0.6f
        val base = h * 0.82f
        for (i in 0 until n) {
            val b = a.band(i, n)
            val bh = b * h * 0.6f + 4f
            val x = w * 0.05f + i * bw
            val top = base - bh
            fill.color = col(i / n.toFloat())
            rect.set(x, top, x + bw * 0.7f, base)
            c.drawRect(rect, fill)
            // 側面
            p2.reset()
            p2.moveTo(x + bw * 0.7f, top); p2.lineTo(x + bw * 0.7f + depth, top - depth)
            p2.lineTo(x + bw * 0.7f + depth, base - depth); p2.lineTo(x + bw * 0.7f, base); p2.close()
            fill.color = col(i / n.toFloat(), 120)
            c.drawPath(p2, fill)
            // 上面
            p2.reset()
            p2.moveTo(x, top); p2.lineTo(x + depth, top - depth)
            p2.lineTo(x + bw * 0.7f + depth, top - depth); p2.lineTo(x + bw * 0.7f, top); p2.close()
            fill.color = col(i / n.toFloat() + 0.1f, 200)
            c.drawPath(p2, fill)
        }
    }

    private fun lineSpec(c: Canvas, a: AudioFrame) {
        path.reset()
        val base = h * 0.8f
        for (i in 0 until n) {
            val x = (i + 0.5f) * w / n
            val y = base - a.band(i, n) * h * 0.6f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            line(c, x, base, x, y, col(i / n.toFloat(), 70), 2f)
        }
        glowPath(c, path, col(a.level), max(2f, r * 0.01f))
    }
}

/**
 * 円形スペクトラム 10種
 * 0=放射バー 1=内外バー 2=ブロブ 3=ドットリング 4=太陽光線
 * 5=二重リング 6=多角形 7=対称ライン 8=衛星 9=螺旋
 */
class CircularSpectrumRenderer(style: Style) : Renderer(style) {

    private val n get() = if (style.count > 0) style.count else 96
    private var spin = 0f

    override fun draw(c: Canvas, a: AudioFrame) {
        spin += dt * 0.3f * style.speed * (0.5f + a.level)
        val base = r * (0.32f + a.bass * 0.08f + a.beat * 0.04f)
        when (v) {
            0 -> radial(c, a, base, inner = false)
            1 -> radial(c, a, base, inner = true)
            2 -> blob(c, a, base)
            3 -> dots(c, a, base)
            4 -> sun(c, a, base)
            5 -> { radial(c, a, base * 0.7f, false, spin); radial(c, a, base * 1.25f, false, -spin * 1.3f, 0.5f) }
            6 -> poly(c, a, base)
            7 -> symmetric(c, a, base)
            8 -> satellites(c, a, base)
            else -> spiral(c, a, base)
        }
    }

    private fun radial(c: Canvas, a: AudioFrame, base: Float, inner: Boolean, rot: Float = spin, hueOff: Float = 0f) {
        stroke.strokeWidth = max(2f, TAU * base / n * 0.55f)
        for (i in 0 until n) {
            val b = a.band(i % (n / 2), n / 2) // 左右対称
            val ang = rot + i * TAU / n - PI / 2
            val len = r * 0.55f * b + 2f
            stroke.color = col(i / n.toFloat() + hueOff)
            val r0 = if (inner) base - len * 0.4f else base
            c.drawLine(px(ang, r0), py(ang, r0), px(ang, base + len), py(ang, base + len), stroke)
        }
    }

    private fun blob(c: Canvas, a: AudioFrame, base: Float) {
        for (layer in 0 until 3) {
            path.reset()
            val pts = 64
            for (i in 0..pts) {
                val k = i % pts
                val b = a.band(if (k < pts / 2) k else pts - k, pts / 2)
                val ang = spin * (1 + layer * 0.3f) + k * TAU / pts
                val rr = base * (1f + layer * 0.25f) + b * r * (0.35f - layer * 0.08f)
                if (i == 0) path.moveTo(px(ang, rr), py(ang, rr)) else path.lineTo(px(ang, rr), py(ang, rr))
            }
            path.close()
            fill.color = col(layer * 0.2f, 80)
            c.drawPath(path, fill)
            glowPath(c, path, col(layer * 0.2f), r * 0.006f)
        }
    }

    private fun dots(c: Canvas, a: AudioFrame, base: Float) {
        for (ringIdx in 0 until 4) {
            val cnt = 36 + ringIdx * 12
            for (i in 0 until cnt) {
                val b = a.band(i % (cnt / 2), cnt / 2)
                val ang = spin * (if (ringIdx % 2 == 0) 1 else -1) + i * TAU / cnt
                val rr = base * (0.7f + ringIdx * 0.35f) + b * r * 0.12f
                dot(c, px(ang, rr), py(ang, rr), r * (0.004f + b * 0.02f), col(ringIdx * 0.15f + i / cnt.toFloat() * 0.3f))
            }
        }
    }

    private fun sun(c: Canvas, a: AudioFrame, base: Float) {
        dot(c, cx, cy, base * 1.4f, col(0f, 30))
        dot(c, cx, cy, base * 0.9f, col(0.05f, 220))
        stroke.strokeWidth = max(1.5f, r * 0.004f)
        for (i in 0 until n) {
            val b = a.band(i % (n / 2), n / 2)
            val ang = spin * 0.5f + i * TAU / n
            stroke.color = col(0.1f + b * 0.3f, (100 + b * 155).toInt())
            c.drawLine(px(ang, base), py(ang, base), px(ang, base + r * (0.1f + b * 0.9f)), py(ang, base + r * (0.1f + b * 0.9f)), stroke)
        }
    }

    private fun poly(c: Canvas, a: AudioFrame, base: Float) {
        for (layer in 0 until 6) {
            val sides = 6
            path.reset()
            val pts = sides * 8
            for (i in 0..pts) {
                val k = i % pts
                val corner = k % 8 == 0
                val b = a.band((k * 3 + layer * 5) % 64, 64)
                val ang = spin * (1 + layer * 0.15f) * (if (layer % 2 == 0) 1 else -1) + k * TAU / pts
                val rr = base * (0.6f + layer * 0.3f) * (if (corner) 1.08f else 1f) + b * r * 0.1f
                if (i == 0) path.moveTo(px(ang, rr), py(ang, rr)) else path.lineTo(px(ang, rr), py(ang, rr))
            }
            glowPath(c, path, col(layer / 6f), r * 0.005f)
        }
    }

    private fun symmetric(c: Canvas, a: AudioFrame, base: Float) {
        for (layer in 0 until 2) {
            path.reset()
            val half = 48
            for (i in 0..half * 2) {
                val k = if (i <= half) i else half * 2 - i
                val b = a.band(k, half + 1)
                val ang = -PI / 2 + i * PI / half
                val rr = base + b * r * (0.5f - layer * 0.2f) * (if (layer == 1) -0.5f else 1f)
                if (i == 0) path.moveTo(px(ang, rr), py(ang, rr)) else path.lineTo(px(ang, rr), py(ang, rr))
            }
            glowPath(c, path, col(layer * 0.5f), r * 0.008f)
        }
    }

    private fun satellites(c: Canvas, a: AudioFrame, base: Float) {
        ring(c, cx, cy, base, col(0f, 200), r * (0.01f + a.bass * 0.03f))
        val groups = 8
        for (g in 0 until groups) {
            val b = a.band(g * 8, 64)
            val orbit = base * (1.3f + g * 0.18f)
            val ang = spin * (1.5f - g * 0.12f) * (if (g % 2 == 0) 1 else -1) + g
            ring(c, cx, cy, orbit, col(g / 8f, 30), 1.5f)
            dot(c, px(ang, orbit), py(ang, orbit), r * (0.015f + b * 0.05f), col(g / 8f))
        }
    }

    private fun spiral(c: Canvas, a: AudioFrame, base: Float) {
        val cnt = 160
        stroke.strokeWidth = max(2f, r * 0.008f)
        for (i in 0 until cnt) {
            val t = i / cnt.toFloat()
            val b = a.band((t * 63).toInt(), 64)
            val ang = spin + t * TAU * 3f
            val rr = base * 0.3f + t * r * 0.75f
            val len = r * 0.02f + b * r * 0.15f
            stroke.color = col(t)
            c.drawLine(px(ang, rr), py(ang, rr), px(ang, rr + len), py(ang, rr + len), stroke)
        }
    }
}
