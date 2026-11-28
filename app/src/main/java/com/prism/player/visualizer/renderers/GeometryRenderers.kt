package com.prism.player.visualizer.renderers

import android.graphics.Canvas
import android.graphics.RectF
import com.prism.player.visualizer.AudioFrame
import com.prism.player.visualizer.Renderer
import com.prism.player.visualizer.Style
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * スパイログラフ・数学曲線 10種
 * 0=スパイログラフ 1=リサージュ3:2 2=リサージュ5:4 3=バラ曲線5 4=バラ曲線7/3
 * 5=エピサイクロイド 6=バタフライ 7=ハーモノグラフ 8=九九の糸掛け 9=フラワーオブライフ
 */
class SpiroRenderer(style: Style) : Renderer(style) {

    private var phase = 0f

    override fun draw(c: Canvas, a: AudioFrame) {
        phase += dt * 0.25f * style.speed * (0.4f + a.level * 1.5f)
        val s = r * 0.85f * (0.85f + a.bass * 0.2f)
        when (v) {
            0 -> curve(c, a, 720, TAU * 10) { t ->
                val R = 1f; val rr = 0.37f + a.mid * 0.06f; val d = 0.55f + a.bass * 0.3f
                val x = (R - rr) * cos(t) + d * cos((R - rr) / rr * t + phase)
                val y = (R - rr) * sin(t) - d * sin((R - rr) / rr * t + phase)
                set(x * s * 0.85f, y * s * 0.85f)
            }
            1 -> curve(c, a, 400, TAU) { t -> set(sin(3 * t + phase) * s, sin(2 * t) * s) }
            2 -> curve(c, a, 500, TAU) { t -> set(sin(5 * t + phase) * s, sin(4 * t + phase * 0.3f) * s) }
            3 -> curve(c, a, 500, TAU) { t ->
                val k = cos(5 * t) * (0.8f + a.band(((t / TAU) * 63).toInt(), 64) * 0.4f)
                set(k * cos(t + phase) * s, k * sin(t + phase) * s)
            }
            4 -> curve(c, a, 900, TAU * 3) { t ->
                val k = cos(7f / 3f * t)
                set(k * cos(t + phase) * s, k * sin(t + phase) * s)
            }
            5 -> curve(c, a, 700, TAU) { t ->
                val k = 7f; val sc = 1f / (k + 2)
                val x = ((k + 1) * cos(t + phase) - cos((k + 1) * t + phase * 2)) * sc
                val y = ((k + 1) * sin(t + phase) - sin((k + 1) * t + phase * 2)) * sc
                set(x * s, y * s)
            }
            6 -> curve(c, a, 1000, TAU * 2) { t ->
                val e = exp(cos(t)) - 2 * cos(4 * t) - sin(t / 12).pow(5)
                set(sin(t) * e * s * 0.24f, -cos(t) * e * s * 0.24f + s * 0.1f)
            }
            7 -> curve(c, a, 1200, TAU * 18) { t ->
                val d = exp(-0.004f * t)
                val x = sin(2.01f * t + phase) * d + sin(3f * t) * d * 0.5f
                val y = sin(3.005f * t) * d + sin(2f * t + phase * 1.5f) * d * 0.5f
                set(x * s * 0.65f, y * s * 0.65f)
            }
            8 -> timesTable(c, a, s)
            else -> flowerOfLife(c, a, s)
        }
    }

    private var ox = 0f
    private var oy = 0f
    private fun set(x: Float, y: Float) { ox = x; oy = y }

    private inline fun curve(c: Canvas, a: AudioFrame, steps: Int, range: Float, fn: (Float) -> Unit) {
        path.reset()
        for (i in 0..steps) {
            fn(i * range / steps)
            val x = cx + ox; val y = cy + oy
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        glowPath(c, path, col(a.level * 0.3f), max(1.5f, r * (0.003f + a.beat * 0.004f)))
    }

    private fun timesTable(c: Canvas, a: AudioFrame, s: Float) {
        val n = 160
        val mult = 2f + (time * 0.05f * style.speed) % 48f
        ring(c, cx, cy, s, col(0f, 80), 1.5f)
        stroke.strokeWidth = max(1f, r * 0.0025f)
        for (i in 0 until n) {
            val a1 = i * TAU / n - PI / 2
            val a2 = (i * mult) % n * TAU / n - PI / 2
            stroke.color = col(i / n.toFloat(), (90 + a.band(i % 64, 64) * 165).toInt())
            c.drawLine(px(a1, s), py(a1, s), px(a2, s), py(a2, s), stroke)
        }
    }

    private fun flowerOfLife(c: Canvas, a: AudioFrame, s: Float) {
        val rr = s * 0.28f * (1f + a.bass * 0.1f)
        val rot = phase
        ring(c, cx, cy, rr, col(0f), r * 0.005f)
        for (layer in 1..2) {
            val cnt = 6 * layer
            for (k in 0 until cnt) {
                val ang = rot * (if (layer == 1) 1 else -1) + k * TAU / cnt
                val d = rr * layer * (if (layer == 2 && k % 2 == 1) 0.866f else 1f)
                val b = a.band((k * 5 + layer * 13) % 64, 64)
                ring(c, px(ang, d), py(ang, d), rr, col(layer * 0.2f + k / cnt.toFloat() * 0.2f, 200), r * (0.003f + b * 0.012f))
            }
        }
        ring(c, cx, cy, rr * 3f, col(0.5f, 150), r * 0.006f)
    }
}

/**
 * マンダラ 10種
 * 0=花弁の層 1=蓮 2=星形多角形 3=点描 4=太陽紋
 * 5=雪の結晶 6=蜘蛛の巣 7=歯車 8=チャクラ 9=フラクタル樹
 */
class MandalaRenderer(style: Style) : Renderer(style) {

    private var spin = 0f
    private val oval = RectF()

    override fun draw(c: Canvas, a: AudioFrame) {
        spin += dt * 0.2f * style.speed * (0.5f + a.level)
        when (v) {
            0 -> petalLayers(c, a)
            1 -> lotus(c, a)
            2 -> starPolys(c, a)
            3 -> dotted(c, a)
            4 -> sunMark(c, a)
            5 -> snowflake(c, a)
            6 -> web(c, a)
            7 -> gears(c, a)
            8 -> chakra(c, a)
            else -> tree(c, a)
        }
    }

    private fun petalLayers(c: Canvas, a: AudioFrame) {
        val layers = 5
        for (L in layers - 1 downTo 0) {
            val cnt = 8 + L * 4
            val dist = r * (0.12f + L * 0.16f)
            val b = a.band(L * 12, 64)
            val len = r * (0.08f + b * 0.12f)
            for (k in 0 until cnt) {
                val ang = spin * (if (L % 2 == 0) 1 else -1) + k * TAU / cnt
                val x = px(ang, dist); val y = py(ang, dist)
                c.save()
                c.rotate(Math.toDegrees(ang.toDouble()).toFloat(), x, y)
                oval.set(x - len, y - len * 0.35f, x + len, y + len * 0.35f)
                fill.color = col(L / layers.toFloat(), 170)
                c.drawOval(oval, fill)
                c.restore()
            }
        }
        dot(c, cx, cy, r * (0.06f + a.beat * 0.04f), col(0.9f))
    }

    private fun lotus(c: Canvas, a: AudioFrame) {
        for (L in 0 until 4) {
            val cnt = 8
            val len = r * (0.85f - L * 0.18f) * (0.85f + a.band(L * 15, 64) * 0.3f)
            for (k in 0 until cnt) {
                val ang = spin * 0.5f + (k + L * 0.5f) * TAU / cnt
                val tipX = px(ang, len); val tipY = py(ang, len)
                val sideW = len * 0.38f
                val lx = px(ang - 0.35f, len * 0.5f) ; val ly = py(ang - 0.35f, len * 0.5f)
                val rx = px(ang + 0.35f, len * 0.5f) ; val ry = py(ang + 0.35f, len * 0.5f)
                path.reset()
                path.moveTo(cx, cy)
                path.quadTo(lx + (lx - cx) * 0.3f, ly + (ly - cy) * 0.3f, tipX, tipY)
                path.quadTo(rx + (rx - cx) * 0.3f, ry + (ry - cy) * 0.3f, cx, cy)
                path.close()
                fill.color = col(L * 0.15f, 70)
                c.drawPath(path, fill)
                stroke.color = col(L * 0.15f + 0.1f); stroke.strokeWidth = max(1.5f, sideW * 0.02f)
                c.drawPath(path, stroke)
            }
        }
    }

    private fun starPolys(c: Canvas, a: AudioFrame) {
        val configs = intArrayOf(5, 2, 7, 3, 8, 3, 9, 4, 12, 5)
        for (i in 0 until configs.size / 2) {
            val n = configs[i * 2]; val k = configs[i * 2 + 1]
            val rr = r * (0.2f + i * 0.17f) * (0.9f + a.band(i * 12, 64) * 0.25f)
            path.reset()
            for (j in 0..n) {
                val ang = spin * (if (i % 2 == 0) 1 else -1) + (j * k % n) * TAU / n - PI / 2
                if (j == 0) path.moveTo(px(ang, rr), py(ang, rr)) else path.lineTo(px(ang, rr), py(ang, rr))
            }
            path.close()
            glowPath(c, path, col(i / 5f), r * 0.005f)
        }
    }

    private fun dotted(c: Canvas, a: AudioFrame) {
        for (L in 0 until 9) {
            val cnt = 6 + L * 6
            val rr = r * (0.08f + L * 0.11f)
            for (k in 0 until cnt) {
                val ang = spin * (if (L % 2 == 0) 0.6f else -0.6f) + k * TAU / cnt
                val b = a.band((k + L * 7) % 64, 64)
                dot(c, px(ang, rr), py(ang, rr), r * (0.006f + b * 0.025f), col(L / 9f))
            }
        }
    }

    private fun sunMark(c: Canvas, a: AudioFrame) {
        val rays = 24
        for (k in 0 until rays) {
            val ang = spin + k * TAU / rays
            val b = a.band(k % 12 * 5, 64)
            val len = r * (if (k % 2 == 0) 0.85f else 0.6f) * (0.7f + b * 0.4f)
            path.reset()
            path.moveTo(px(ang - 0.08f, r * 0.25f), py(ang - 0.08f, r * 0.25f))
            path.lineTo(px(ang, len), py(ang, len))
            path.lineTo(px(ang + 0.08f, r * 0.25f), py(ang + 0.08f, r * 0.25f))
            path.close()
            fill.color = col(k % 2 * 0.15f, 200)
            c.drawPath(path, fill)
        }
        dot(c, cx, cy, r * 0.25f, col(0.05f))
        ring(c, cx, cy, r * 0.18f * (1 + a.beat * 0.2f), col(0.5f), r * 0.01f)
    }

    private fun snowflake(c: Canvas, a: AudioFrame) {
        for (arm in 0 until 6) {
            val ang = spin * 0.3f + arm * TAU / 6
            val len = r * (0.6f + a.bass * 0.3f)
            line(c, cx, cy, px(ang, len), py(ang, len), col(0f), r * 0.01f)
            for (k in 1..5) {
                val d = len * k / 6f
                val bx = px(ang, d); val by = py(ang, d)
                val bl = len * (0.08f + a.band(k * 10, 64) * 0.25f) * (1f - k / 8f)
                for (side in intArrayOf(-1, 1)) {
                    val ba = ang + side * PI / 3
                    line(c, bx, by, bx + cos(ba) * bl, by + sin(ba) * bl, col(k / 6f), r * 0.007f)
                }
            }
        }
        polygon(path, cx, cy, r * 0.1f, 6, spin)
        glowPath(c, path, col(0.5f), r * 0.006f)
    }

    private fun web(c: Canvas, a: AudioFrame) {
        val spokes = 16
        for (k in 0 until spokes) {
            val ang = spin * 0.2f + k * TAU / spokes
            line(c, cx, cy, px(ang, r), py(ang, r), col(0f, 120), 1.5f)
        }
        for (ringIdx in 1..9) {
            path.reset()
            for (k in 0..spokes) {
                val ang = spin * 0.2f + (k % spokes) * TAU / spokes
                val b = a.band((k % spokes) * 4, 64)
                val rr = r * ringIdx / 10f * (0.9f + b * 0.25f)
                if (k == 0) path.moveTo(px(ang, rr), py(ang, rr)) else path.lineTo(px(ang, rr), py(ang, rr))
            }
            glowPath(c, path, col(ringIdx / 10f), max(1.5f, r * 0.003f))
        }
    }

    private fun gears(c: Canvas, a: AudioFrame) {
        data class G(val x: Float, val y: Float, val rad: Float, val teeth: Int, val dir: Int)
        val list = listOf(
            G(cx, cy, r * 0.35f, 16, 1),
            G(cx + r * 0.6f, cy - r * 0.35f, r * 0.22f, 10, -1),
            G(cx - r * 0.55f, cy + r * 0.45f, r * 0.25f, 11, -1),
            G(cx - r * 0.5f, cy - r * 0.55f, r * 0.15f, 7, -1),
            G(cx + r * 0.5f, cy + r * 0.6f, r * 0.18f, 8, -1),
        )
        for ((i, g) in list.withIndex()) {
            val b = a.band(i * 12, 64)
            val rot = spin * 3f * g.dir * (0.35f / (g.rad / r))
            path.reset()
            val pts = g.teeth * 4
            for (k in 0..pts) {
                val ang = rot + k * TAU / pts
                val tooth = (k % 4 == 1 || k % 4 == 2)
                val rr = g.rad * (if (tooth) 1.15f + b * 0.1f else 1f)
                if (k == 0) path.moveTo(g.x + cos(ang) * rr, g.y + sin(ang) * rr) else path.lineTo(g.x + cos(ang) * rr, g.y + sin(ang) * rr)
            }
            path.close()
            fill.color = col(i / 5f, 90)
            c.drawPath(path, fill)
            glowPath(c, path, col(i / 5f), r * 0.004f)
            ring(c, g.x, g.y, g.rad * 0.3f, col(i / 5f + 0.3f), r * 0.008f)
        }
    }

    private fun chakra(c: Canvas, a: AudioFrame) {
        for (L in 0 until 7) {
            val segs = 3 + L * 2
            val rr = r * (0.12f + L * 0.12f)
            val b = a.band(L * 9, 64)
            stroke.strokeWidth = r * (0.02f + b * 0.05f)
            stroke.color = col(L / 7f, 220)
            oval.set(cx - rr, cy - rr, cx + rr, cy + rr)
            val sweepDeg = 360f / segs * 0.7f
            val rotDeg = Math.toDegrees((spin * (L + 1) * 0.4f * (if (L % 2 == 0) 1 else -1)).toDouble()).toFloat()
            for (k in 0 until segs) c.drawArc(oval, rotDeg + k * 360f / segs, sweepDeg, false, stroke)
        }
    }

    private fun tree(c: Canvas, a: AudioFrame) {
        val spread = 0.35f + a.mid * 0.4f + sin(time * 0.5f) * 0.1f
        for (arm in 0 until 6) {
            branch(c, a, cx, cy, spin * 0.4f + arm * TAU / 6, r * (0.28f + a.bass * 0.1f), 6, spread)
        }
    }

    private fun branch(c: Canvas, a: AudioFrame, x: Float, y: Float, ang: Float, len: Float, depth: Int, spread: Float) {
        if (depth == 0 || len < 2f) return
        val x2 = x + cos(ang) * len
        val y2 = y + sin(ang) * len
        line(c, x, y, x2, y2, col(depth / 7f, 230), max(1f, depth * r * 0.003f))
        val shrink = 0.68f + a.band((6 - depth) * 10, 64) * 0.08f
        branch(c, a, x2, y2, ang - spread, len * shrink, depth - 1, spread)
        branch(c, a, x2, y2, ang + spread, len * shrink, depth - 1, spread)
    }
}
