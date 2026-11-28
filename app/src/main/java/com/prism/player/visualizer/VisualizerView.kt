package com.prism.player.visualizer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * ビジュアライザーを描く View。
 *  - オフスクリーンのビットマップ(画質設定で縮小)に描き、残像は黒の半透明で薄めて作る
 *  - 画面が消えている/見えていない間は解析も描画も止めて電池を節約(再生には影響しない)
 */
class VisualizerView(context: Context) : View(context) {

    private val analyzer = AudioAnalyzer()

    private var preset: Preset = Presets.byId(0)
    private var renderer: Renderer = preset.create()

    private var sessionId = -1
    private var permitted = false
    private var shown = false

    /** 描画解像度の倍率(0.4〜1.0)。低いほど軽い */
    var quality = 0.7f
        set(v) {
            val q = v.coerceIn(0.35f, 1f)
            if (q != field) { field = q; allocate(width, height) }
        }

    private var buf: Bitmap? = null
    private var bufCanvas: Canvas? = null
    private val dst = Rect()
    private val blit = Paint(Paint.FILTER_BITMAP_FLAG)
    private val fade = Paint()

    private val startNs = System.nanoTime()
    private var lastNs = 0L

    val isLive: Boolean get() = analyzer.isLive

    fun setPreset(p: Preset) {
        if (p.id == preset.id) return
        preset = p
        renderer = p.create()
        bufCanvas?.drawColor(Color.BLACK)
    }

    fun setAudioSession(id: Int, hasPermission: Boolean) {
        if (id == sessionId && hasPermission == permitted) return
        sessionId = id
        permitted = hasPermission
        if (shown) analyzer.attach(sessionId, permitted)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        updateShown(visibility == VISIBLE && isAttachedToWindow)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateShown(windowVisibility == VISIBLE)
    }

    override fun onDetachedFromWindow() {
        updateShown(false)
        super.onDetachedFromWindow()
    }

    private fun updateShown(v: Boolean) {
        if (v == shown) return
        shown = v
        if (v) {
            analyzer.attach(sessionId, permitted)
            lastNs = 0L
            postInvalidateOnAnimation()
        } else {
            analyzer.release() // 画面オフ中は解析を止める(音楽は止まらない)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        allocate(w, h)
    }

    private fun allocate(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val bw = max(1, (w * quality).roundToInt())
        val bh = max(1, (h * quality).roundToInt())
        if (buf?.width == bw && buf?.height == bh) return
        buf?.recycle()
        val b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        buf = b
        bufCanvas = Canvas(b).also { it.drawColor(Color.BLACK) }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val b = buf
        val bc = bufCanvas
        if (b == null || bc == null) {
            canvas.drawColor(Color.BLACK)
            if (shown) postInvalidateOnAnimation()
            return
        }
        val now = System.nanoTime()
        val dt = if (lastNs == 0L) 1f / 60f else ((now - lastNs) / 1e9f).coerceIn(0.001f, 0.1f)
        lastNs = now
        val t = (now - startNs) / 1e9f

        analyzer.tick(t, dt)

        // 残像: 前のフレームを黒で薄める
        val trail = renderer.style.trail
        if (trail <= 0.01f) {
            bc.drawColor(Color.BLACK)
        } else {
            val k = (1f - trail).coerceIn(0.03f, 1f)
            // フレームレートに依存しにくいように補正
            val perFrame = 1f - Math.pow((1f - k).toDouble(), (dt * 60f).toDouble()).toFloat()
            fade.color = Color.argb((perFrame * 255).roundToInt().coerceIn(6, 255), 0, 0, 0)
            bc.drawRect(0f, 0f, b.width.toFloat(), b.height.toFloat(), fade)
        }

        val saveCount = bc.save()
        runCatching { renderer.render(bc, b.width, b.height, analyzer.frame, t, dt) }
        bc.restoreToCount(saveCount)

        dst.set(0, 0, width, height)
        canvas.drawBitmap(b, null, dst, blit)

        if (shown) postInvalidateOnAnimation()
    }
}
