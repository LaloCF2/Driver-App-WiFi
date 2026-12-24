package com.lalocf.wifidriver.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.min

/** Señal de 0 a 4. */
class SenalView(c: Context, private val nivel: Int, private val color: Int) : View(c) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = RectF()
    override fun onDraw(cv: Canvas) {
        val u = min(width, height) / 24f; val cx = width / 2f; val cy = 19 * u
        p.strokeWidth = 2.4f * u
        for (k in 1..3) {
            p.color = if (nivel > k) color else Color.LINEA
            r.set(cx - 4.7f * k * u, cy - 4.7f * k * u, cx + 4.7f * k * u, cy + 4.7f * k * u); cv.drawArc(r, 225f, 90f, false, p)
        }
        p.style = Paint.Style.FILL; p.color = if (nivel > 0) color else Color.LINEA; cv.drawCircle(cx, cy, 1.9f * u, p); p.style = Paint.Style.STROKE
    }
}
