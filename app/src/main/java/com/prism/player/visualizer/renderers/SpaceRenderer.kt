package com.prism.player.visualizer.renderers

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import com.prism.player.visualizer.AudioFrame
import com.prism.player.visualizer.Renderer
import com.prism.player.visualizer.Style
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * 宇宙・トンネル 10種
 * 0=ワープ星空 1=ハイパースペース 2=四角トンネル 3=円トンネル 4=六角トンネル
 * 5=シンセウェイブ 6=星の輪 7=ワームホール 8=デジタルレイン 9=オーロラ
 */
class SpaceRenderer(style: Style) : Renderer(style) {

    private val rnd = Random(42 + v)
    private val starCount = 420
    private val sx = FloatArray(starCount) { rnd.nextFloat() * 2 - 1 }
    private val sy = FloatArray(starCount) { rnd.nextFloat() * 2 - 1 }
    private val sz = FloatArray(starCount) { rnd.nextFloat() }
    private var travel = 0f

    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.MONOSPACE }
    private var drops = FloatArray(0)
    private var speeds = FloatArray(0)
    private val glyphs = "アイウエオカキクケコサシスセソタチツテトナニヌネノハヒフヘホマミムメモヤユヨラリルレロワン0123456789"

    override fun onResize() {
        val cols = (w / max(8f, r * 0.05f)).toInt().coerceIn(8, 80)
        drops = FloatArray(cols) { rnd.nextFloat() * h }
        speeds = FloatArray(cols) { 0.5f + rnd.nextFloat() }
    }

    override fun draw(c: Canvas, a: AudioFrame) {
        val speed = (0.25f + a.level * 1.6f + a.beat * 0.8f) * style.speed
        travel += dt * speed
        when (v) {
            0 -> stars(c, a, speed, lines = false)
            1 -> stars(c, a, speed * 1.8f, lines = true)
            2 -> tunnel(c, a, 4, PI / 4)
            3 -> tunnel(c, a, 0, 0f)
            4 -> tunnel(c, a, 6, 0f)
            5 -> synthwave(c, a)
            6 -> starRings(c, a)
            7 -> wormhole(c, a)
            8 -> rain(c, a)
            else -> aurora(c, a)
        }
    }

    private fun stars(c: Canvas, a: AudioFrame, speed: Float, lines: Boolean) {
        val focal = r * 0.9f
        for (i in 0 until starCount) {
            val oldZ = sz[i]
            sz[i] -= dt * speed * 0.5f
            if (sz[i] <= 0.02f) {
                sz[i] = 1f; sx[i] = rnd.nextFloat() * 2 - 1; sy[i] = rnd.nextFloat() * 2 - 1
                continue
            }
            val x = cx + sx[i] / sz[i] * focal
            val y = cy + sy[i] / sz[i] * focal
            if (x < 0 || x > w || y < 0 || y > h) continue
            val bright = ((1f - sz[i]) * 255).toInt()
            val size = (1f - sz[i]) * r * 0.012f + 0.5f
            if (lines) {
                val ox = cx + sx[i] / oldZ * focal
                val oy = cy + sy[i] / oldZ * focal
                line(c, ox, oy, x, y, col(i / starCount.toFloat() * 0.3f + a.treble * 0.3f, bright), size)
            } else {
                dot(c, x, y, size, col(i / starCount.toFloat() * 0.2f, bright))
            }
        }
    }

    private fun tunnel(c: Canvas, a: AudioFrame, sides: Int, rot0: Float) {
        val layers = 18
        val wobX = sin(time * 0.7f) * r * 0.15f
        val wobY = cos(time * 0.5f) * r * 0.1f
        for (k in 0 until layers) {
            val z = ((k + travel * 3f) % layers) / layers // 0 奥 → 1 手前
            val depth = z * z
            val rr = r * 0.05f + depth * r * 2.2f
            val ox = cx + wobX * (1 - z)
            val oy = cy + wobY * (1 - z)
            val b = a.band((k * 4) % 64, 64)
            val color = col(k / layers.toFloat() + b * 0.2f, (depth * 255).toInt().coerceIn(30, 255))
            val width = max(1.5f, depth * r * 0.03f * (0.5f + b))
            if (sides == 0) {
                ring(c, ox, oy, rr, color, width)
            } else {
                polygon(path, ox, oy, rr, sides, rot0 + time * 0.2f * style.speed + k * 0.05f)
                stroke.color = color; stroke.strokeWidth = width
                c.drawPath(path, stroke)
            }
        }
    }

    private fun synthwave(c: Canvas, a: AudioFrame) {
        val horizon = h * 0.55f
        // 太陽
        val sunR = r * (0.45f + a.bass * 0.08f)
        val sunY = horizon - sunR * 0.55f
        for (i in 0 until 14) {
            val y0 = sunY - sunR + i * sunR * 2 / 14
            val gap = if (i > 6) (i - 6) * sunR * 0.012f else 0f
            c.save()
            c.clipRect(0f, y0 + gap, w, y0 + sunR * 2 / 14)
            dot(c, cx, sunY, sunR, col(i / 28f))
            c.restore()
        }
        // 地平線より下を塗る
        fill.color = 0xFF07001A.toInt()
        fill.xfermode = null
        c.drawRect(0f, horizon, w, h, fill)
        // 格子
        val gridColor = col(0.6f, 200)
        val n = 16
        for (i in 0..n) {
            val z = ((i + (travel * 2f) % 1f) / n)
            val y = horizon + (h - horizon) * z * z
            line(c, 0f, y, w, y, gridColor, 1f + z * 3f)
        }
        for (i in -12..12) {
            val xb = cx + i * w * 0.12f
            line(c, cx + i * w * 0.01f, horizon, xb, h, gridColor, 2f)
        }
        // 山並みのスペクトラム
        path.reset(); path.moveTo(0f, horizon)
        for (i in 0..48) path.lineTo(i * w / 48, horizon - a.band(if (i < 24) 24 - i else i - 24, 25) * h * 0.18f)
        path.lineTo(w, horizon); path.close()
        fill.color = col(0.65f, 160)
        c.drawPath(path, fill)
    }

    private fun starRings(c: Canvas, a: AudioFrame) {
        for (ringIdx in 0 until 8) {
            val cnt = 24 + ringIdx * 6
            val rr = r * (0.15f + ringIdx * 0.13f) * (1f + a.bass * 0.15f)
            val dir = if (ringIdx % 2 == 0) 1 else -1
            for (i in 0 until cnt) {
                val ang = dir * travel * (0.6f + ringIdx * 0.1f) + i * TAU / cnt
                val b = a.band((i * 2 + ringIdx * 7) % 64, 64)
                dot(c, px(ang, rr), py(ang, rr), r * (0.004f + b * 0.015f), col(ringIdx / 8f, (120 + b * 135).toInt()))
            }
        }
    }

    private fun wormhole(c: Canvas, a: AudioFrame) {
        val arms = 6
        for (arm in 0 until arms) {
            path.reset()
            for (k in 0 until 80) {
                val t = k / 80f
                val ang = arm * TAU / arms + t * 6f - travel * 2f
                val rr = r * 1.3f * t * t
                val x = px(ang, rr); val y = py(ang, rr)
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            glowPath(c, path, col(arm / arms.toFloat() + a.level * 0.2f), r * (0.004f + a.band(arm * 10, 64) * 0.012f))
        }
        dot(c, cx, cy, r * (0.04f + a.beat * 0.05f), 0xFF000000.toInt())
    }

    private fun rain(c: Canvas, a: AudioFrame) {
        val cols = drops.size
        val cw = w / cols
        text.textSize = cw * 1.05f
        text.xfermode = fill.xfermode
        for (i in 0 until cols) {
            val b = a.band(i * 64 / cols, 64)
            drops[i] += cw * speeds[i] * (0.25f + a.level * 0.9f + b * 0.6f) * dt * 60f * 0.5f
            if (drops[i] > h + cw * 8) { drops[i] = -rnd.nextFloat() * h * 0.3f; speeds[i] = 0.5f + rnd.nextFloat() }
            val ch = glyphs[(rnd.nextInt(glyphs.length))]
            text.color = 0xFFFFFFFF.toInt()
            c.drawText(ch.toString(), i * cw, drops[i], text)
            text.color = col(i / cols.toFloat() * 0.3f, 200)
            val ch2 = glyphs[((drops[i] / cw).toInt() + i * 7).mod(glyphs.length)]
            c.drawText(ch2.toString(), i * cw, drops[i] - cw * 1.1f, text)
        }
    }

    private fun aurora(c: Canvas, a: AudioFrame) {
        for (layer in 0 until 5) {
            path.reset()
            val pts = 40
            val baseY = h * (0.25f + layer * 0.08f)
            for (i in 0..pts) {
                val x = i * w / pts
                val y = baseY + sin(i * 0.25f + time * (0.4f + layer * 0.15f) + layer) * h * 0.06f +
                    a.band((i + layer * 9) % 64, 64) * h * 0.08f
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            for (i in pts downTo 0) {
                val x = i * w / pts
                path.lineTo(x, baseY + h * (0.25f + a.bass * 0.2f) + sin(i * 0.2f + time * 0.3f) * h * 0.03f)
            }
            path.close()
            fill.color = col(layer / 5f, 45 + (a.level * 50).toInt())
            c.drawPath(path, fill)
        }
    }
}
