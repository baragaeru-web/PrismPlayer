package com.prism.player.visualizer.renderers

import android.graphics.Canvas
import com.prism.player.visualizer.AudioFrame
import com.prism.player.visualizer.ParticlePool
import com.prism.player.visualizer.Renderer
import com.prism.player.visualizer.Style
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.random.Random

/**
 * 波紋 10種
 * 0=ビート波紋 1=同心パルス 2=雨粒 3=ソナー 4=六角波紋
 * 5=四角波紋 6=干渉縞 7=呼吸する円 8=周波数リング 9=ハロー
 */
class RippleRenderer(style: Style) : Renderer(style) {

    private val waves = ParticlePool(120)
    private val rnd = Random(9 + v)
    private var lastBeat = -1
    private var sweep = 0f

    override fun draw(c: Canvas, a: AudioFrame) {
        val beat = a.beatCount != lastBeat
        lastBeat = a.beatCount
        when (v) {
            0, 4, 5 -> {
                if (beat) spawn(cx, cy, a)
                if (rnd.nextFloat() < a.level * 0.08f) spawn(cx, cy, a)
                drawWaves(c, a, when (v) { 4 -> 6; 5 -> 4; else -> 0 })
            }
            1 -> pulse(c, a)
            2 -> {
                if (rnd.nextFloat() < 0.05f + a.level * 0.4f || beat) spawn(rnd.nextFloat() * w, rnd.nextFloat() * h, a, 0.4f)
                drawWaves(c, a, 0)
            }
            3 -> sonar(c, a, beat)
            6 -> interference(c, a)
            7 -> breathing(c, a)
            8 -> freqRings(c, a)
            else -> halo(c, a)
        }
    }

    private fun spawn(x0: Float, y0: Float, a: AudioFrame, scale: Float = 1f) {
        waves.spawn().apply {
            x = x0; y = y0; life = 0f; maxLife = 2.2f
            size = r * 0.01f * (1 + a.bass * 3) * scale
            b = scale
            hue = a.beatCount * 0.07f + rnd.nextFloat() * 0.1f
        }
    }

    private fun drawWaves(c: Canvas, a: AudioFrame, sides: Int) {
        waves.forEachAlive { p ->
            p.life += dt * style.speed
            if (p.life > p.maxLife) { p.alive = false; return@forEachAlive }
            val t = p.life / p.maxLife
            val rr = r * 1.5f * t * p.b + r * 0.02f
            val alpha = ((1 - t) * 255).toInt()
            val width = max(1.5f, p.size * (1 - t))
            if (sides == 0) {
                ring(c, p.x, p.y, rr, col(p.hue, alpha), width)
            } else {
                polygon(path, p.x, p.y, rr, sides, p.hue * 3 + t * 0.6f)
                stroke.color = col(p.hue, alpha); stroke.strokeWidth = width
                c.drawPath(path, stroke)
            }
        }
    }

    private fun pulse(c: Canvas, a: AudioFrame) {
        for (k in 0 until 12) {
            val b = a.band(k * 5, 64)
            val phase = (time * 0.3f * style.speed + k / 12f) % 1f
            val rr = r * 1.2f * phase
            ring(c, cx, cy, rr, col(k / 12f, ((1 - phase) * 255).toInt()), r * (0.004f + b * 0.04f))
        }
    }

    private fun sonar(c: Canvas, a: AudioFrame, beat: Boolean) {
        sweep += dt * (1.2f + a.level * 2) * style.speed
        for (k in 1..4) ring(c, cx, cy, r * 0.24f * k, col(0.3f, 60), 1.5f)
        line(c, cx - r, cy, cx + r, cy, col(0.3f, 40), 1f)
        line(c, cx, cy - r, cx, cy + r, col(0.3f, 40), 1f)
        for (k in 0 until 20) {
            val ang = sweep - k * 0.03f
            line(c, cx, cy, px(ang, r * 0.96f), py(ang, r * 0.96f), col(0.35f, 200 - k * 10), r * 0.01f)
        }
        if (beat || rnd.nextFloat() < a.treble * 0.2f) {
            val ang = sweep
            val rr = r * (0.2f + rnd.nextFloat() * 0.75f)
            spawn(px(ang, rr), py(ang, rr), a, 0.12f)
        }
        drawWaves(c, a, 0)
        waves.forEachAlive { p -> dot(c, p.x, p.y, r * 0.012f, col(p.hue + 0.5f, ((1 - p.life / p.maxLife) * 255).toInt())) }
    }

    private fun interference(c: Canvas, a: AudioFrame) {
        val d = r * (0.35f + a.bass * 0.2f)
        val ax = cx + cos(time * 0.4f) * d; val ay = cy + sin(time * 0.4f) * d * 0.5f
        val bx = cx - cos(time * 0.4f) * d; val by = cy - sin(time * 0.4f) * d * 0.5f
        val spacing = r * 0.09f
        val shift = (time * 60f * style.speed * (0.5f + a.level)) % spacing
        for (k in 0 until 22) {
            val rr = k * spacing + shift
            ring(c, ax, ay, rr, col(0f + k * 0.02f, 150), max(1.5f, r * 0.006f))
            ring(c, bx, by, rr, col(0.5f + k * 0.02f, 150), max(1.5f, r * 0.006f))
        }
    }

    private fun breathing(c: Canvas, a: AudioFrame) {
        val rr = r * (0.28f + a.bass * 0.12f + sin(time * 1.2f) * 0.03f)
        ring(c, cx, cy, rr, col(0f), r * 0.008f)
        for (k in 0 until 6) {
            val ang = k * TAU / 6 + time * 0.1f * style.speed
            val d = rr * (1f + a.mid * 0.3f)
            ring(c, px(ang, d), py(ang, d), rr, col(k / 6f, 200), r * (0.004f + a.band(k * 10, 64) * 0.02f))
        }
        ring(c, cx, cy, rr * 2f * (1f + a.mid * 0.3f), col(0.5f, 120), r * 0.004f)
    }

    private fun freqRings(c: Canvas, a: AudioFrame) {
        val rings = 16
        for (k in 0 until rings) {
            val b = a.band(k * 4, 64)
            val rr = r * (0.08f + k * 0.06f)
            ring(c, cx, cy, rr, col(k / rings.toFloat(), (60 + b * 195).toInt()), max(1f, r * 0.045f * b))
        }
    }

    private fun halo(c: Canvas, a: AudioFrame) {
        for (k in 12 downTo 1) {
            val t = k / 12f
            dot(c, cx, cy, r * t * (0.6f + a.bass * 0.6f), col(t * 0.5f + a.level * 0.2f, (18 + (1 - t) * 30).toInt()))
        }
        for (k in 0 until 3) {
            val rr = r * (0.3f + k * 0.18f) * (1 + a.beat * 0.15f)
            ring(c, cx, cy, rr, col(k * 0.15f, 200), r * 0.004f)
        }
    }
}
