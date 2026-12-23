package com.vast.safestride

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

/** Small top-down view of the map being built / used (for a sighted helper, the supervisor, or a demo). */
class MapView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    class Data(val map: RecordedMap, val x: Float, val z: Float, val headingDeg: Double, val building: Boolean)
    @Volatile var data: Data? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val d = data ?: return
        val g = d.map.grid
        val xs = ArrayList<Float>(); val zs = ArrayList<Float>()
        for (k in g.corridor) { val pt = g.point(k); xs.add(pt[0]); zs.add(pt[1]) }
        xs.add(d.x); zs.add(d.z)
        if (xs.isEmpty()) return
        val minX = xs.min() - 1f; val maxX = xs.max() + 1f; val minZ = zs.min() - 1f; val maxZ = zs.max() + 1f
        val s = minOf(width / (maxX - minX), height / (maxZ - minZ))
        fun sx(x: Float) = (x - minX) * s
        fun sz(z: Float) = (z - minZ) * s
        val half = max(1f, g.cell * s / 2f)
        p.style = Paint.Style.FILL; p.color = Color.argb(110, 120, 200, 255)
        for (k in g.corridor) { val pt = g.point(k); canvas.drawRect(sx(pt[0]) - half, sz(pt[1]) - half, sx(pt[0]) + half, sz(pt[1]) + half, p) }
        p.color = Color.rgb(230, 60, 60)
        for (k in g.occupied) { val pt = g.point(k); canvas.drawRect(sx(pt[0]) - half, sz(pt[1]) - half, sx(pt[0]) + half, sz(pt[1]) + half, p) }
        p.color = Color.YELLOW; p.textSize = 22f
        for (l in d.map.landmarks) { canvas.drawCircle(sx(l.x), sz(l.z), 5f, p); canvas.drawText(l.label, sx(l.x) + 7f, sz(l.z), p) }
        p.color = Color.CYAN
        for ((n, v) in d.map.places) { canvas.drawCircle(sx(v[0]), sz(v[1]), 8f, p); canvas.drawText(n, sx(v[0]) + 10f, sz(v[1]) - 6f, p) }
        // user: green arrow pointing along the compass heading (north = up on screen because z = -north)
        val a = Math.toRadians(d.headingDeg); val ux = sx(d.x); val uz = sz(d.z)
        val fx = Math.sin(a).toFloat(); val fz = (-Math.cos(a)).toFloat()
        val path = Path().apply {
            moveTo(ux + fx * 16f, uz + fz * 16f); lineTo(ux - fz * 9f - fx * 8f, uz + fx * 9f - fz * 8f); lineTo(ux + fz * 9f - fx * 8f, uz - fx * 9f - fz * 8f); close() }
        p.color = Color.GREEN; canvas.drawPath(path, p)
        if (d.building) { p.color = Color.RED; canvas.drawCircle(width - 18f, 18f, 8f, p) }
    }
}
