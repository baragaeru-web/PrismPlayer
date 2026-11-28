package com.prism.player.visualizer

import com.prism.player.visualizer.renderers.CircularSpectrumRenderer
import com.prism.player.visualizer.renderers.KaleidoscopeRenderer
import com.prism.player.visualizer.renderers.MandalaRenderer
import com.prism.player.visualizer.renderers.ParticleRenderer
import com.prism.player.visualizer.renderers.RippleRenderer
import com.prism.player.visualizer.renderers.SpaceRenderer
import com.prism.player.visualizer.renderers.SpectrumRenderer
import com.prism.player.visualizer.renderers.SpiroRenderer
import com.prism.player.visualizer.renderers.WaveRenderer

class Preset(
    val id: Int,
    val name: String,
    val category: String,
    val style: Style,
    private val factory: (Style) -> Renderer,
) {
    /** プリセットごとに状態(粒子など)を持つので、表示のたびに新しく作る */
    fun create(): Renderer = factory(style)
}

/** ビジュアライザー 100種類 */
object Presets {

    val all: List<Preset> by lazy { build() }
    val categories: List<String> by lazy { all.map { it.category }.distinct() }

    fun byId(id: Int): Preset = all.getOrElse(id) { all[0] }

    private fun build(): List<Preset> {
        val list = ArrayList<Preset>()
        fun add(name: String, cat: String, style: Style, f: (Style) -> Renderer) {
            list += Preset(list.size, name, cat, style, f)
        }
        val palettes = Palette.entries

        // ---------------------------------------------------------------- 万華鏡 20種
        val seeds = listOf("花弁", "波形", "結晶", "光粒", "輪舞")
        val seedTrail = floatArrayOf(0.55f, 0.75f, 0.45f, 0.85f, 0.6f)
        val segs = intArrayOf(6, 8, 12, 16)
        var pi = 0
        for (seg in segs) {
            for ((si, seed) in seeds.withIndex()) {
                add(
                    "万華鏡・$seed ${seg}面", "万華鏡",
                    Style(
                        variant = si, count = seg,
                        palette = palettes[(pi * 5 + 3) % palettes.size],
                        speed = 0.7f + (pi % 3) * 0.3f,
                        trail = seedTrail[si],
                        additive = si == 3 || si == 1,
                        mirror = true,
                    ),
                    ::KaleidoscopeRenderer
                )
                pi++
            }
        }

        // ---------------------------------------------------------------- 残り 8系統 × 10種
        data class Family(
            val cat: String,
            val names: List<String>,
            val trails: FloatArray,
            val pals: List<Palette>,
            val additive: Set<Int>,
            val make: (Style) -> Renderer,
        )

        val families = listOf(
            Family(
                "スペクトラム",
                listOf("クラシックバー", "ミラーバー", "LEDメーター", "ピークキャップ", "山脈", "ガラスの柱", "スペクトログラム", "センターバー", "立体バー", "ラインスペクトラム"),
                floatArrayOf(0f, 0.3f, 0f, 0f, 0.4f, 0f, 0f, 0.3f, 0f, 0.6f),
                listOf(Palette.RAINBOW, Palette.NEON, Palette.TOXIC, Palette.SUNSET, Palette.OCEAN, Palette.ICE, Palette.FIRE, Palette.SAKURA, Palette.JEWEL, Palette.CYBER),
                setOf(9),
                ::SpectrumRenderer,
            ),
            Family(
                "円形",
                listOf("放射バー", "内外バー", "ブロブ", "ドットリング", "太陽光線", "二重リング", "多角形", "対称ライン", "衛星", "螺旋バー"),
                floatArrayOf(0.4f, 0.5f, 0.5f, 0.7f, 0.6f, 0.5f, 0.7f, 0.75f, 0.85f, 0.5f),
                listOf(Palette.RAINBOW, Palette.AURORA, Palette.SAKURA, Palette.NEON, Palette.GOLD, Palette.CYBER, Palette.ICE, Palette.FIRE, Palette.JEWEL, Palette.SUNSET),
                setOf(3, 4, 7, 8),
                ::CircularSpectrumRenderer,
            ),
            Family(
                "波形",
                listOf("オシロスコープ", "ネオン波形", "ミラー波形", "残響ライン", "塗り波形", "円形波形", "三重波", "ドット波形", "リボン", "XYスコープ"),
                floatArrayOf(0.5f, 0.7f, 0.6f, 0f, 0.4f, 0.75f, 0.6f, 0.8f, 0.6f, 0.85f),
                listOf(Palette.TOXIC, Palette.NEON, Palette.CYBER, Palette.OCEAN, Palette.SUNSET, Palette.AURORA, Palette.RAINBOW, Palette.GOLD, Palette.SAKURA, Palette.ICE),
                setOf(1, 5, 7, 9),
                ::WaveRenderer,
            ),
            Family(
                "パーティクル",
                listOf("噴水", "ビート爆発", "火の粉", "銀河", "蛍", "泡", "紙吹雪", "彗星", "スパーク", "渦"),
                floatArrayOf(0.7f, 0.8f, 0.85f, 0.85f, 0.8f, 0.5f, 0.3f, 0.9f, 0.75f, 0.88f),
                listOf(Palette.OCEAN, Palette.RAINBOW, Palette.FIRE, Palette.AURORA, Palette.TOXIC, Palette.ICE, Palette.JEWEL, Palette.CYBER, Palette.GOLD, Palette.NEON),
                setOf(0, 1, 2, 3, 4, 7, 8, 9),
                ::ParticleRenderer,
            ),
            Family(
                "宇宙・トンネル",
                listOf("ワープ星空", "ハイパースペース", "四角トンネル", "円トンネル", "六角トンネル", "シンセウェイブ", "星の輪", "ワームホール", "デジタルレイン", "オーロラ"),
                floatArrayOf(0.6f, 0.75f, 0.5f, 0.55f, 0.5f, 0f, 0.8f, 0.8f, 0.9f, 0.85f),
                listOf(Palette.ICE, Palette.CYBER, Palette.NEON, Palette.OCEAN, Palette.JEWEL, Palette.SUNSET, Palette.GOLD, Palette.AURORA, Palette.TOXIC, Palette.AURORA),
                setOf(0, 1, 6, 7, 9),
                ::SpaceRenderer,
            ),
            Family(
                "波紋",
                listOf("ビート波紋", "同心パルス", "雨粒", "ソナー", "六角波紋", "四角波紋", "干渉縞", "呼吸する円", "周波数リング", "ハロー"),
                floatArrayOf(0.6f, 0.5f, 0.6f, 0.8f, 0.6f, 0.6f, 0.4f, 0.7f, 0.5f, 0.6f),
                listOf(Palette.OCEAN, Palette.NEON, Palette.ICE, Palette.TOXIC, Palette.JEWEL, Palette.FIRE, Palette.CYBER, Palette.SAKURA, Palette.RAINBOW, Palette.GOLD),
                setOf(0, 2, 3, 6, 9),
                ::RippleRenderer,
            ),
            Family(
                "幾何学カーブ",
                listOf("スパイログラフ", "リサージュ 3:2", "リサージュ 5:4", "バラ曲線", "バラ曲線 7/3", "エピサイクロイド", "バタフライ", "ハーモノグラフ", "糸掛け曼荼羅", "フラワーオブライフ"),
                floatArrayOf(0.85f, 0.8f, 0.8f, 0.8f, 0.85f, 0.8f, 0.8f, 0.7f, 0.5f, 0.7f),
                listOf(Palette.RAINBOW, Palette.CYBER, Palette.NEON, Palette.SAKURA, Palette.JEWEL, Palette.GOLD, Palette.AURORA, Palette.OCEAN, Palette.SUNSET, Palette.ICE),
                setOf(0, 1, 2, 3, 4, 5, 6, 7),
                ::SpiroRenderer,
            ),
            Family(
                "マンダラ",
                listOf("花弁の層", "蓮", "星形多角形", "点描マンダラ", "太陽紋", "雪の結晶", "蜘蛛の巣", "歯車", "チャクラ", "フラクタル樹"),
                floatArrayOf(0.5f, 0.6f, 0.75f, 0.7f, 0.5f, 0.7f, 0.7f, 0.3f, 0.6f, 0.75f),
                listOf(Palette.SAKURA, Palette.JEWEL, Palette.NEON, Palette.RAINBOW, Palette.FIRE, Palette.ICE, Palette.CYBER, Palette.GOLD, Palette.AURORA, Palette.TOXIC),
                setOf(2, 3, 5, 6, 9),
                ::MandalaRenderer,
            ),
        )

        for (fam in families) {
            for (i in 0 until 10) {
                add(
                    fam.names[i], fam.cat,
                    Style(
                        variant = i,
                        palette = fam.pals[i],
                        trail = fam.trails[i],
                        additive = i in fam.additive,
                        speed = 1f,
                    ),
                    fam.make
                )
            }
        }
        check(list.size == 100) { "プリセットは100種類のはず: ${list.size}" }
        return list
    }
}
