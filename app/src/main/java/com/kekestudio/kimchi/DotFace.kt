package com.kekestudio.kimchi

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/** JAI 얼굴 "닷": 빨강 둥근 네모 + 흰 눈 두 개(docs/art/v5/dot.svg 와 같은 모양). 가끔 깜빡이고, 일하는 중이면 눈이 좌우로 움직인다 */
class DotFace(ctx: Context) : View(ctx) {
    var working = false
        set(v) { if (field != v) { field = v; invalidate() } }

    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val eye = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val box = RectF()
    private val t0 = SystemClock.uptimeMillis()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        box.set(0f, 0f, w.toFloat(), h.toFloat())
        body.shader = LinearGradient(w * 0.2f, 0f, w * 0.8f, h.toFloat(),
            intArrayOf(0xFFFF6A45.toInt(), 0xFFF03A23.toInt(), 0xFFC81E12.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        shine.shader = RadialGradient(w * 0.3f, h * 0.18f, w * 0.75f,
            intArrayOf(0x60FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.6f), Shader.TileMode.CLAMP)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val r = w * 0.375f
        c.drawRoundRect(box, r, r, body); c.drawRoundRect(box, r, r, shine)
        val t = SystemClock.uptimeMillis() - t0
        // 4초마다 0.16초 깜빡임
        val p = t % 4000
        val open = if (p < 160) kotlin.math.abs(p - 80) / 80f else 1f
        val dx = if (working) sin(t / 260.0).toFloat() * w * 0.06f else 0f
        val rx = w * 0.0725f; val ry = h * 0.105f * open.coerceAtLeast(0.12f); val cy = h * 0.47f
        c.drawOval(w * 0.345f - rx + dx, cy - ry, w * 0.345f + rx + dx, cy + ry, eye)
        c.drawOval(w * 0.655f - rx + dx, cy - ry, w * 0.655f + rx + dx, cy + ry, eye)
        if (!isShown) return
        // 움직일 때만 매 프레임, 아니면 다음 깜빡임까지 쉰다
        if (working || p < 160) postInvalidateOnAnimation() else postInvalidateDelayed(4000 - p)
    }
}
