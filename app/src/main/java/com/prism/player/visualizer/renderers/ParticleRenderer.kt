package com.prism.player.visualizer.renderers

import android.graphics.Canvas
import android.graphics.RectF
import com.prism.player.visualizer.AudioFrame
import com.prism.player.visualizer.ParticlePool
import com.prism.player.visualizer.Renderer
import com.prism.player.visualizer.Style
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * パーティクル 10種
 * 0=噴水 1=ビート爆発 2=火の粉 3=銀河 4=蛍
 * 5=泡 6=紙吹雪 7=彗星 8=スパーク 9=渦
 */
class ParticleRenderer(style: Style) : Renderer(style) {

    private val pool = ParticlePool(700)
    private val rnd = Random(v * 31 + 7)
    private var lastBeat = -1
    private var acc = 0f
    private val rect = RectF()

    override fun draw(c: Canvas, a: AudioFrame) {
        val beatNow = a.beatCount != lastBeat
        lastBeat = a.beatCount
        acc += dt * 60f
        val steps = acc.toInt().coerceAtMost(4)
        acc -= steps
        repeat(steps) { emit(a, beatNow) }
        update(a)
        drawAll(c, a)
    }

    private fun f(lo: Float, hi: Float) = lo + rnd.nextFloat() * (hi - lo)

    private fun emit(a: AudioFrame, beat: Boolean) {
        val s = r * 0.01f
        when (v) {
            0 -> repeat((2 + a.level * 8).toInt()) {
                pool.spawn().apply {
                    x = cx + f(-1f, 1f) * r * 0.05f; y = h * 0.95f
                    val ang = -PI / 2 + f(-0.35f, 0.35f)
                    val sp = r * f(0.025f, 0.045f) * (0.6f + a.bass)
                    vx = cos(ang) * sp; vy = sin(ang) * sp
                    life = 0f; maxLife = f(1.5f, 3f); size = s * f(0.6f, 1.6f); hue = f(0f, 0.3f)
                }
            }
            1 -> if (beat) repeat(90) {
                pool.spawn().apply {
                    x = cx; y = cy
                    val ang = f(0f, TAU); val sp = r * f(0.01f, 0.05f) * (0.5f + a.bass)
                    vx = cos(ang) * sp; vy = sin(ang) * sp
                    life = 0f; maxLife = f(0.8f, 1.8f); size = s * f(0.5f, 1.4f); hue = a.beatCount * 0.13f + f(0f, 0.15f)
                }
            }
            2 -> repeat((1 + a.level * 5).toInt()) {
                pool.spawn().apply {
                    x = f(0f, w); y = h + s
                    vx = f(-0.5f, 0.5f) * s; vy = -r * f(0.004f, 0.012f) * (0.5f + a.level * 2)
                    life = 0f; maxLife = f(2f, 5f); size = s * f(0.3f, 1f); hue = f(0f, 0.25f)
                }
            }
            3 -> repeat(2) {
                pool.spawn().apply {
                    this.a = f(0f, TAU); b = r * f(0.05f, 1.1f)
                    life = 0f; maxLife = f(3f, 7f); size = s * f(0.3f, 1.2f); hue = b / r * 0.5f
                }
            }
            4 -> if (rnd.nextFloat() < 0.3f + a.level) {
                pool.spawn().apply {
                    x = f(0f, w); y = f(0f, h); vx = 0f; vy = 0f
                    life = 0f; maxLife = f(2f, 5f); size = s * f(0.6f, 1.8f); hue = f(0f, 1f); this.a = f(0f, 100f)
                }
            }
            5 -> if (rnd.nextFloat() < 0.15f + a.level * 0.6f) {
                pool.spawn().apply {
                    x = f(0f, w); y = h + s * 5; vy = -r * f(0.003f, 0.008f); vx = 0f
                    life = 0f; maxLife = 8f; size = s * f(1f, 4f) * (0.6f + a.bass); hue = f(0f, 0.4f); this.a = f(0f, TAU)
                }
            }
            6 -> repeat(if (beat) 40 else 1) {
                pool.spawn().apply {
                    x = f(0f, w); y = -s * 3; vx = f(-1f, 1f) * s * 0.3f; vy = r * f(0.004f, 0.01f)
                    life = 0f; maxLife = 6f; size = s * f(0.8f, 1.6f); hue = f(0f, 1f); this.a = f(0f, TAU); b = f(-4f, 4f)
                }
            }
            7 -> if (beat || rnd.nextFloat() < 0.04f) {
                pool.spawn().apply {
                    val ang = f(0f, TAU)
                    x = cx + cos(ang) * r * 1.4f; y = cy + sin(ang) * r * 1.4f
                    val to = ang + PI + f(-0.4f, 0.4f); val sp = r * f(0.02f, 0.04f)
                    vx = cos(to) * sp; vy = sin(to) * sp
                    life = 0f; maxLife = 3f; size = s * f(1.5f, 3f); hue = f(0f, 1f)
                }
            }
            8 -> for (band in 0 until 16) {
                val b = a.band(band, 16)
                if (rnd.nextFloat() < b * 0.5f) pool.spawn().apply {
                    x = (band + 0.5f) * w / 16; y = h * 0.92f
                    vx = f(-1f, 1f) * s * 0.4f; vy = -r * b * f(0.02f, 0.04f)
                    life = 0f; maxLife = f(0.6f, 1.4f); size = s * f(0.3f, 0.8f); hue = band / 16f
                }
            }
            else -> repeat((2 + a.level * 6).toInt()) {
                pool.spawn().apply {
                    this.a = f(0f, TAU); b = r * f(1.0f, 1.4f)
                    life = 0f; maxLife = 6f; size = s * f(0.4f, 1.2f); hue = f(0f, 0.5f)
                }
            }
        }
    }

    private fun update(a: AudioFrame) {
        val g = r * 0.0009f
        pool.forEachAlive { p ->
            p.life += dt
            if (p.life > p.maxLife) { p.alive = false; return@forEachAlive }
            when (v) {
                0 -> { p.vy += g; p.x += p.vx; p.y += p.vy }
                1 -> { p.vx *= 0.97f; p.vy *= 0.97f; p.x += p.vx; p.y += p.vy }
                2 -> { p.x += p.vx + sin(time * 2 + p.y * 0.01f) * 0.8f; p.y += p.vy }
                3 -> {
                    p.a += dt * (0.2f + a.level * 1.2f) * style.speed * (r / (p.b + r * 0.2f))
                    p.x = cx + cos(p.a) * p.b; p.y = cy + sin(p.a) * p.b * 0.55f
                }
                4 -> {
                    p.vx += sin(time + p.a) * 0.08f; p.vy += cos(time * 1.3f + p.a) * 0.08f
                    p.vx *= 0.96f; p.vy *= 0.96f; p.x += p.vx; p.y += p.vy
                }
                5 -> { p.y += p.vy * (1 + a.level); p.x += sin(time * 3 + p.a) * 1.2f }
                6 -> { p.y += p.vy; p.x += p.vx + sin(time + p.a) * 0.6f; p.a += p.b * dt }
                7 -> { p.x += p.vx; p.y += p.vy }
                8 -> { p.vy += g * 2; p.x += p.vx; p.y += p.vy }
                else -> {
                    p.a += dt * (0.5f + a.level * 2f) * style.speed
                    p.b *= 0.992f - a.bass * 0.01f
                    p.x = cx + cos(p.a) * p.b; p.y = cy + sin(p.a) * p.b
                    if (p.b < r * 0.02f) p.alive = false
                }
            }
            if (p.y > h * 1.2f || p.y < -h * 0.2f || p.x < -w * 0.2f || p.x > w * 1.2f) p.alive = false
        }
    }

    private fun drawAll(c: Canvas, a: AudioFrame) {
        pool.forEachAlive { p ->
            val t = p.life / p.maxLife
            val alpha = ((1f - t) * 255).toInt().coerceIn(0, 255)
            when (v) {
                4 -> {
                    val blink = (0.5f + 0.5f * sin(time * 4 + p.a)) * (1f - t)
                    dot(c, p.x, p.y, p.size * 3, col(p.hue, (blink * 40).toInt()))
                    dot(c, p.x, p.y, p.size, col(p.hue, (blink * 255).toInt()))
                }
                5 -> ring(c, p.x, p.y, p.size, col(p.hue, 200), 2f)
                6 -> {
                    c.save()
                    c.rotate(Math.toDegrees(p.a.toDouble()).toFloat(), p.x, p.y)
                    rect.set(p.x - p.size, p.y - p.size * 0.5f * cos(p.a * 2), p.x + p.size, p.y + p.size * 0.5f * cos(p.a * 2))
                    fill.color = col(p.hue, 230)
                    c.drawRect(rect, fill)
                    c.restore()
                }
                7 -> {
                    val len = hypot(p.vx, p.vy).coerceAtLeast(0.01f)
                    line(c, p.x, p.y, p.x - p.vx / len * r * 0.25f, p.y - p.vy / len * r * 0.25f, col(p.hue, 90), p.size)
                    dot(c, p.x, p.y, p.size, col(p.hue))
                }
                8, 0 -> line(c, p.x, p.y, p.x - p.vx * 2, p.y - p.vy * 2, col(p.hue + a.level * 0.2f, alpha), p.size)
                else -> dot(c, p.x, p.y, p.size * (if (v == 1) 1f + a.beat else 1f), col(p.hue, alpha))
            }
        }
    }
}
