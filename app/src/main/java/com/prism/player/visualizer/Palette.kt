package com.prism.player.visualizer

import android.graphics.Color

/** ビジュアライザーの配色。256段階のLUTを持ち、t(0..1) で色を引く */
enum class Palette(val label: String, private vararg val stops: Int) {
    RAINBOW("虹"),
    FIRE("炎", 0xFF200000.toInt(), 0xFFB31200.toInt(), 0xFFFF6A00.toInt(), 0xFFFFD000.toInt(), 0xFFFFFFB0.toInt()),
    OCEAN("海", 0xFF001A40.toInt(), 0xFF0050A0.toInt(), 0xFF00A6D6.toInt(), 0xFF6BF2FF.toInt(), 0xFFE0FFFF.toInt()),
    NEON("ネオン", 0xFFFF00C8.toInt(), 0xFF7A00FF.toInt(), 0xFF00E5FF.toInt(), 0xFF00FF88.toInt()),
    SAKURA("桜", 0xFFFFE3EE.toInt(), 0xFFFFA6C9.toInt(), 0xFFFF5C9A.toInt(), 0xFFFFFFFF.toInt()),
    AURORA("オーロラ", 0xFF00FF9C.toInt(), 0xFF00B3FF.toInt(), 0xFF8A2BE2.toInt(), 0xFF00FFD5.toInt()),
    GOLD("金", 0xFF4A2C00.toInt(), 0xFFB8860B.toInt(), 0xFFFFD700.toInt(), 0xFFFFF5C0.toInt()),
    ICE("氷", 0xFFFFFFFF.toInt(), 0xFFB3E5FC.toInt(), 0xFF4FC3F7.toInt(), 0xFF7986CB.toInt()),
    TOXIC("毒", 0xFF1B5E20.toInt(), 0xFF76FF03.toInt(), 0xFFEEFF41.toInt(), 0xFF00E676.toInt()),
    SUNSET("夕焼け", 0xFF2D0B59.toInt(), 0xFFC2185B.toInt(), 0xFFFF7043.toInt(), 0xFFFFCA28.toInt()),
    CYBER("サイバー", 0xFF00FFFF.toInt(), 0xFFFF00FF.toInt(), 0xFFFFFF00.toInt()),
    JEWEL("宝石", 0xFFE0115F.toInt(), 0xFF0F52BA.toInt(), 0xFF50C878.toInt(), 0xFF9966CC.toInt(), 0xFFFFC87C.toInt());

    private val lut: IntArray by lazy { build() }

    private fun build(): IntArray {
        val out = IntArray(256)
        if (stops.isEmpty()) {
            val hsv = floatArrayOf(0f, 0.9f, 1f)
            for (i in 0 until 256) { hsv[0] = i / 256f * 360f; out[i] = Color.HSVToColor(hsv) }
            return out
        }
        // 端が繋がるように循環グラデーションにする
        val n = stops.size
        for (i in 0 until 256) {
            val x = i / 256f * n
            val a = x.toInt() % n
            val b = (a + 1) % n
            out[i] = lerpColor(stops[a], stops[b], x - x.toInt())
        }
        return out
    }

    /** t は 0..1(範囲外でも循環する) */
    fun color(t: Float): Int {
        var x = t - kotlin.math.floor(t)
        if (x.isNaN()) x = 0f
        return lut[(x * 255f).toInt().coerceIn(0, 255)]
    }

    fun color(t: Float, alpha: Int): Int = (color(t) and 0x00FFFFFF) or (alpha.coerceIn(0, 255) shl 24)

    companion object {
        fun lerpColor(c1: Int, c2: Int, f: Float): Int {
            val a = (Color.alpha(c1) + (Color.alpha(c2) - Color.alpha(c1)) * f).toInt()
            val r = (Color.red(c1) + (Color.red(c2) - Color.red(c1)) * f).toInt()
            val g = (Color.green(c1) + (Color.green(c2) - Color.green(c1)) * f).toInt()
            val b = (Color.blue(c1) + (Color.blue(c2) - Color.blue(c1)) * f).toInt()
            return Color.argb(a, r, g, b)
        }
    }
}
