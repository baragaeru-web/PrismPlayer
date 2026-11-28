package com.prism.player.ui

import android.content.Context
import com.prism.player.visualizer.Presets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** ビジュアライザー自動切り替えの順番 */
enum class SwitchOrder(val label: String) { SEQUENTIAL("順番"), RANDOM("ランダム") }

/** 自動切り替えで巡回する範囲 */
enum class SwitchScope(val label: String) { ALL("100種類すべて"), FAVORITES("★お気に入りだけ"), CATEGORY("今の系統だけ") }

/** アプリ設定(SharedPreferences に保存) */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _presetId = MutableStateFlow(prefs.getInt("preset", 0))
    val presetId: StateFlow<Int> = _presetId.asStateFlow()

    private val _quality = MutableStateFlow(prefs.getFloat("quality", 0.7f))
    val quality: StateFlow<Float> = _quality.asStateFlow()

    /** ビジュアライザーの上に歌詞を重ねる */
    private val _lyricsOverlay = MutableStateFlow(prefs.getBoolean("lyricsOverlay", true))
    val lyricsOverlay: StateFlow<Boolean> = _lyricsOverlay.asStateFlow()

    // ------------------------------------------------------------ 自動切り替え

    // 旧バージョンの設定("autoCycle" 秒、0=しない)から引き継ぐ
    private val legacy = prefs.getInt("autoCycle", 0)

    /** 自動切り替えのオン/オフ */
    private val _autoEnabled = MutableStateFlow(prefs.getBoolean("autoEnabled", legacy > 0))
    val autoEnabled: StateFlow<Boolean> = _autoEnabled.asStateFlow()

    /** 切り替えまでの時間(秒) */
    private val _autoSeconds = MutableStateFlow(prefs.getInt("autoSeconds", if (legacy > 0) legacy else 30))
    val autoSeconds: StateFlow<Int> = _autoSeconds.asStateFlow()

    private val _autoOrder = MutableStateFlow(
        SwitchOrder.entries.getOrElse(prefs.getInt("autoOrder", 0)) { SwitchOrder.SEQUENTIAL }
    )
    val autoOrder: StateFlow<SwitchOrder> = _autoOrder.asStateFlow()

    private val _autoScope = MutableStateFlow(
        SwitchScope.entries.getOrElse(prefs.getInt("autoScope", 0)) { SwitchScope.ALL }
    )
    val autoScope: StateFlow<SwitchScope> = _autoScope.asStateFlow()

    /** 再生画面の表示(0=ジャケット 1=歌詞 2=ビジュアライザー) */
    private val _nowMode = MutableStateFlow(prefs.getInt("nowMode", 1))
    val nowMode: StateFlow<Int> = _nowMode.asStateFlow()

    private val _favorites = MutableStateFlow(prefs.getStringSet("favPresets", emptySet())!!.mapNotNull { it.toIntOrNull() }.toSet())
    val favorites: StateFlow<Set<Int>> = _favorites.asStateFlow()

    fun setPreset(id: Int) { _presetId.value = id; prefs.edit().putInt("preset", id).apply() }
    fun setQuality(q: Float) { _quality.value = q; prefs.edit().putFloat("quality", q).apply() }
    fun setLyricsOverlay(b: Boolean) { _lyricsOverlay.value = b; prefs.edit().putBoolean("lyricsOverlay", b).apply() }
    fun setNowMode(m: Int) { _nowMode.value = m; prefs.edit().putInt("nowMode", m).apply() }

    fun setAutoEnabled(b: Boolean) { _autoEnabled.value = b; prefs.edit().putBoolean("autoEnabled", b).apply() }
    fun setAutoSeconds(s: Int) {
        val v = s.coerceIn(MIN_SECONDS, MAX_SECONDS)
        _autoSeconds.value = v
        prefs.edit().putInt("autoSeconds", v).apply()
    }
    fun setAutoOrder(o: SwitchOrder) { _autoOrder.value = o; bag.clear(); prefs.edit().putInt("autoOrder", o.ordinal).apply() }
    fun setAutoScope(s: SwitchScope) { _autoScope.value = s; bag.clear(); prefs.edit().putInt("autoScope", s.ordinal).apply() }

    fun toggleFavorite(id: Int) {
        val s = _favorites.value.toMutableSet()
        if (!s.add(id)) s.remove(id)
        _favorites.value = s
        bag.clear()
        prefs.edit().putStringSet("favPresets", s.map { it.toString() }.toSet()).apply()
    }

    /** 巡回対象のプリセットID(条件に合うものが1つ以下なら全体を使う) */
    fun cyclePool(current: Int = _presetId.value): List<Int> {
        val all = Presets.all.map { it.id }
        val pool = when (_autoScope.value) {
            SwitchScope.ALL -> all
            SwitchScope.FAVORITES -> _favorites.value.sorted()
            SwitchScope.CATEGORY -> {
                val cat = Presets.byId(current).category
                Presets.all.filter { it.category == cat }.map { it.id }
            }
        }
        return if (pool.size >= 2) pool else all
    }

    /**
     * ランダム用の「袋」。全部を1回ずつ出し切るまで同じものが出ない
     * (完全なランダムだと同じものが続いたり、なかなか出ないものがあるため)
     */
    private val bag = ArrayDeque<Int>()

    /** 次に切り替えるプリセットを決めて切り替える */
    fun switchToNext() {
        val current = _presetId.value
        val pool = cyclePool(current)
        val next = when (_autoOrder.value) {
            SwitchOrder.SEQUENTIAL -> pool.firstOrNull { it > current } ?: pool.first()
            SwitchOrder.RANDOM -> {
                bag.removeAll { it !in pool }
                if (bag.isEmpty()) {
                    bag.addAll(pool.shuffled())
                    // 袋の詰め直し直後に今と同じものが先頭に来ないように
                    if (bag.size > 1 && bag.first() == current) bag.addLast(bag.removeFirst())
                }
                var n = bag.removeFirst()
                if (n == current && bag.isNotEmpty()) { bag.addLast(n); n = bag.removeFirst() }
                n
            }
        }
        setPreset(next)
    }

    companion object {
        const val MIN_SECONDS = 5
        const val MAX_SECONDS = 60 * 60
    }
}
