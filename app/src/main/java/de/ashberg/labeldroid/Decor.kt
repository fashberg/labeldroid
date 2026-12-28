package de.ashberg.labeldroid

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Zierrahmen und Zierlinien, gezeichnet in Druckpunkten. */
object Decor {
    /** Rahmen nach Gruppen: Überschrift zu (Kennung, Name). */
    val FRAME_GROUPS = listOf(
        R.string.frames_simple to listOf(
            "" to R.string.style_plain,
            "double" to R.string.style_double,
            "bold" to R.string.style_bold,
            "round" to R.string.style_round,
            "pill" to R.string.style_pill,
            "octagon" to R.string.style_octagon,
            "shadow" to R.string.style_shadow,
            "brackets" to R.string.style_brackets,
            "rails" to R.string.style_rails,
            "dash" to R.string.style_stitch,
            "dots" to R.string.style_dots,
        ),
        R.string.frames_ornate to listOf(
            "ticket" to R.string.style_ticket,
            "vintage" to R.string.style_vintage,
            "deco" to R.string.style_deco,
            "corners" to R.string.style_corners,
            "curls" to R.string.style_swirl,
            "plaque" to R.string.style_plaque,
            "leaves" to R.string.style_leaves,
        ),
        R.string.frames_pattern to listOf(
            "scallop" to R.string.style_scallop,
            "stamp" to R.string.style_stamp,
            "zigzag" to R.string.style_zigzag,
            "checker" to R.string.style_checker,
            "meander" to R.string.style_meander,
            "rope" to R.string.style_rope,
        ),
        R.string.frames_festive to listOf(
            "candy" to R.string.style_candy,
            "bunting" to R.string.style_bunting,
            "lights" to R.string.style_lights,
            "hearts" to R.string.style_hearts,
            "stars" to R.string.style_stars,
            "snow" to R.string.style_snow,
            "flowers" to R.string.style_flowers,
            "paws" to R.string.style_paws,
        ),
        R.string.frames_shapes to listOf(
            "arrowl" to R.string.style_arrowl,
            "arrowr" to R.string.style_arrowr,
            "tag" to R.string.style_tag,
            "bubble" to R.string.style_bubble,
            "ribbon" to R.string.style_ribbon,
            "truck" to R.string.style_truck,
            "notebook" to R.string.style_notebook,
            "film" to R.string.style_film,
            "plate" to R.string.style_plate,
            "tech" to R.string.style_tech,
        ),
    )
    val FRAMES = FRAME_GROUPS.flatMap { it.second }
    val LINES = listOf(
        "" to R.string.style_plain, "dash" to R.string.style_dashed, "dots" to R.string.style_dots, "wave" to R.string.style_wave,
        "diamond" to R.string.style_diamond, "swirl" to R.string.style_swirl,
    )

    /** Rahmen um das ganze Etikett, seitlich mit etwas mehr Abstand. */
    fun around(d: Doc, style: String) = Element(1, Kind.RECT, 12f, 4f, d.w - 24f, d.h - 8f, style = style)

    fun lineHeight(style: String, s: Float) = when (style) {
        "wave" -> 3 * s + 4
        "diamond" -> 3 * s + 5
        "swirl" -> 4 * s + 6
        else -> s
    }

    private fun stroke(p: Paint, s: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = p.color; style = Paint.Style.STROKE; strokeWidth = s
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    private fun plain(c: Canvas, w: Float, h: Float, at: Float, s: Float, p: Paint) {
        c.drawRect(at, at, w - at, at + s, p); c.drawRect(at, h - at - s, w - at, h - at, p)
        c.drawRect(at, at, at + s, h - at, p); c.drawRect(w - at - s, at, w - at, h - at, p)
    }

    /** Rechteck mit nach innen gewölbten Ecken. */
    private fun ticket(w: Float, h: Float, at: Float, r: Float) = Path().apply {
        moveTo(at + r, at); lineTo(w - at - r, at)
        arcTo(RectF(w - at - r, at - r, w - at + r, at + r), 180f, -90f)
        lineTo(w - at, h - at - r)
        arcTo(RectF(w - at - r, h - at - r, w - at + r, h - at + r), 270f, -90f)
        lineTo(at + r, h - at)
        arcTo(RectF(at - r, h - at - r, at + r, h - at + r), 0f, -90f)
        lineTo(at, at + r)
        arcTo(RectF(at - r, at - r, at + r, at + r), 90f, -90f)
        close()
    }

    /** Ruft [f] für jede Ecke im gespiegelten Koordinatensystem der linken oberen Ecke auf. */
    private fun corners(c: Canvas, w: Float, h: Float, f: () -> Unit) {
        for ((sx, sy) in listOf(1f to 1f, -1f to 1f, 1f to -1f, -1f to -1f)) {
            c.save(); c.translate(if (sx < 0) w else 0f, if (sy < 0) h else 0f); c.scale(sx, sy); f(); c.restore()
        }
    }

    /** Punkte entlang der vier Seiten in gleichmäßigen Schritten von etwa [step]. */
    private fun side(len: Float, step: Float) = max(1, (len / step).roundToInt()).let { n -> n to len / n }

    private fun poly(vararg v: Float) = Path().apply {
        moveTo(v[0], v[1])
        for (k in 2 until v.size step 2) lineTo(v[k], v[k + 1])
        close()
    }

    /** Kleines Motiv für die Ecken, r ist der halbe Durchmesser. */
    private fun motif(style: String, x: Float, y: Float, r: Float) = Path().apply {
        when (style) {
            "hearts" -> {
                moveTo(x, y + r)
                cubicTo(x - 1.7f * r, y - 0.1f * r, x - 0.8f * r, y - 1.4f * r, x, y - 0.4f * r)
                cubicTo(x + 0.8f * r, y - 1.4f * r, x + 1.7f * r, y - 0.1f * r, x, y + r)
            }
            "stars" -> for (k in 0..9) {
                val a = PI * k / 5 - PI / 2
                val l = if (k % 2 == 0) r else r * 0.45f
                val px = x + l * cos(a).toFloat(); val py = y + l * sin(a).toFloat()
                if (k == 0) moveTo(px, py) else lineTo(px, py)
            }
            "flowers" -> {
                for (k in 0..4) {
                    val a = 2 * PI * k / 5 - PI / 2
                    val petal = Path().apply { addCircle(x + 0.58f * r * cos(a).toFloat(), y + 0.58f * r * sin(a).toFloat(), 0.42f * r, Path.Direction.CW) }
                    op(petal, Path.Op.UNION)
                }
                op(Path().apply { addCircle(x, y, 0.26f * r, Path.Direction.CW) }, Path.Op.DIFFERENCE)
            }
            "paws" -> {
                addOval(RectF(x - 0.6f * r, y - 0.05f * r, x + 0.6f * r, y + 0.95f * r), Path.Direction.CW)
                for ((dx, dy) in listOf(-0.78f to -0.2f, -0.28f to -0.68f, 0.28f to -0.68f, 0.78f to -0.2f))
                    addCircle(x + dx * r, y + dy * r, 0.23f * r, Path.Direction.CW)
            }
        }
        close()
    }

    fun frame(c: Canvas, w: Float, h: Float, style: String, s: Float, p: Paint) {
        val i = s / 2
        val line = stroke(p, s)
        val thin = stroke(p, max(1.5f, s / 2))
        val solid = Paint(p).apply { isAntiAlias = true }
        val r = minOf(14f, w / 4, h / 4)
        when (style) {
            "double" -> { plain(c, w, h, 0f, s, p); plain(c, w, h, s * 2 + 1, max(1f, (s / 2).roundToInt().toFloat()), p) }
            "round" -> c.drawRoundRect(i, i, w - i, h - i, r, r, line)
            "dash" -> c.drawRoundRect(i, i, w - i, h - i, r, r, line.apply { pathEffect = DashPathEffect(floatArrayOf(9f, 4f + 2 * s), 0f) })
            "ticket" -> c.drawPath(ticket(w, h, i, r), line)
            "vintage" -> {
                c.drawPath(ticket(w, h, i, r), line)
                val at = s + 4
                c.drawPath(ticket(w, h, at, r), thin)
                corners(c, w, h) { c.drawCircle(r / 3, r / 3, r / 4, p) }
            }
            "deco" -> {
                val a = r * 0.45f
                val path = Path().apply {
                    for (k in 0..3) {
                        val fx = k == 1 || k == 2; val fy = k >= 2
                        fun x(v: Float) = if (fx) w - v else v
                        fun y(v: Float) = if (fy) h - v else v
                        val pts = listOf(i to i + 2 * a, i + a to i + 2 * a, i + a to i + a, i + 2 * a to i + a, i + 2 * a to i)
                        (if (k % 2 == 0) pts else pts.reversed()).forEachIndexed { n, (px, py) ->
                            if (k == 0 && n == 0) moveTo(x(px), y(py)) else lineTo(x(px), y(py))
                        }
                    }
                    close()
                }
                c.drawPath(path, line)
                corners(c, w, h) { c.drawRect(0f, 0f, a * 0.8f, a * 0.8f, p) }
            }
            "corners" -> corners(c, w, h) {
                val l = minOf(28f, w / 3, h / 3)
                c.drawRect(0f, 0f, l, s, p); c.drawRect(0f, 0f, s, l, p)
                c.drawRect(2 * s, 2 * s, l * 0.6f, 3 * s, p); c.drawRect(2 * s, 2 * s, 3 * s, l * 0.6f, p)
            }
            "curls" -> {
                val k = minOf(20f, w / 4, h / 4)
                c.drawLine(k * 1.5f, i, w - k * 1.5f, i, line); c.drawLine(k * 1.5f, h - i, w - k * 1.5f, h - i, line)
                c.drawLine(i, k * 1.5f, i, h - k * 1.5f, line); c.drawLine(w - i, k * 1.5f, w - i, h - k * 1.5f, line)
                corners(c, w, h) {
                    c.drawPath(Path().apply {
                        moveTo(k * 1.5f, i); cubicTo(k * 0.5f, i, i, k * 0.5f, i, k * 1.5f)
                        moveTo(k * 1.5f, i); cubicTo(k * 1.3f, k * 0.8f, k * 0.7f, k * 0.9f, k * 0.75f, k * 0.5f)
                        moveTo(i, k * 1.5f); cubicTo(k * 0.8f, k * 1.3f, k * 0.9f, k * 0.7f, k * 0.5f, k * 0.75f)
                    }, thin)
                    c.drawCircle(k * 0.75f, k * 0.5f, s * 0.7f, p); c.drawCircle(k * 0.5f, k * 0.75f, s * 0.7f, p)
                }
            }
            "dots" -> {
                val d = s * 0.9f
                val (nx, dx) = side(w - 2 * d, 3.2f * s)
                val (ny, dy) = side(h - 2 * d, 3.2f * s)
                for (n in 0..nx) { c.drawCircle(d + n * dx, d, d, p); c.drawCircle(d + n * dx, h - d, d, p) }
                for (n in 1 until ny) { c.drawCircle(d, d + n * dy, d, p); c.drawCircle(w - d, d + n * dy, d, p) }
            }
            "scallop", "zigzag" -> {
                val depth = 5f
                val at = i + depth
                val len = if (style == "zigzag") 12f else 20f
                val (nx, dx) = side(w - 2 * at, len)
                val (ny, dy) = side(h - 2 * at, len)
                val path = Path().apply { moveTo(at, at) }
                var x = at; var y = at
                fun step(ex: Float, ey: Float, ox: Float, oy: Float) {
                    if (style == "zigzag") { path.lineTo((x + ex) / 2 + ox, (y + ey) / 2 + oy); path.lineTo(ex, ey) }
                    else path.quadTo((x + ex) / 2 + ox * 2, (y + ey) / 2 + oy * 2, ex, ey)
                    x = ex; y = ey
                }
                for (n in 1..nx) step(at + n * dx, at, 0f, -depth)
                for (n in 1..ny) step(w - at, at + n * dy, depth, 0f)
                for (n in 1..nx) step(w - at - n * dx, h - at, 0f, depth)
                for (n in 1..ny) step(at, h - at - n * dy, -depth, 0f)
                path.close()
                c.drawPath(path, line)
            }
            "candy" -> {
                val t = 2 * s + 2
                c.save()
                c.clipPath(Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    addRoundRect(0f, 0f, w, h, r, r, Path.Direction.CW)
                    addRoundRect(t, t, w - t, h - t, r - t / 2, r - t / 2, Path.Direction.CW)
                })
                val stripe = stroke(p, 5f).apply { strokeCap = Paint.Cap.BUTT }
                var x = -h
                while (x < w + h) { c.drawLine(x, h, x + h, 0f, stripe); x += 14f }
                c.restore()
                c.drawRoundRect(0.5f, 0.5f, w - 0.5f, h - 0.5f, r, r, stroke(p, 1f))
                c.drawRoundRect(t, t, w - t, h - t, r - t / 2, r - t / 2, stroke(p, 1f))
            }
            "bold" -> { plain(c, w, h, 0f, 2 * s, p); plain(c, w, h, 2 * s + 3, max(1f, (s / 2).roundToInt().toFloat()), p) }
            "pill" -> c.drawRoundRect(i, i, w - i, h - i, h / 2, h / 2, line)
            "octagon" -> c.drawPath(poly(i + r, i, w - i - r, i, w - i, i + r, w - i, h - i - r, w - i - r, h - i, i + r, h - i, i, h - i - r, i, i + r), line)
            "shadow" -> {
                val d = s + 2
                val shade = Path().apply { addRoundRect(d, d, w, h, r, r, Path.Direction.CW) }
                shade.op(Path().apply { addRoundRect(0f, 0f, w - d, h - d, r, r, Path.Direction.CW) }, Path.Op.DIFFERENCE)
                c.drawPath(shade, solid)
                c.drawRoundRect(i, i, w - d - i, h - d - i, r, r, line)
            }
            "brackets" -> {
                val l = minOf(18f, w / 5)
                for ((x, dx) in listOf(0f to l, w to -l)) {
                    c.drawRect(minOf(x, x + dx), 0f, max(x, x + dx), s, p); c.drawRect(minOf(x, x + dx), h - s, max(x, x + dx), h, p)
                    if (x == 0f) c.drawRect(0f, 0f, s, h, p) else c.drawRect(w - s, 0f, w, h, p)
                }
            }
            "rails" -> {
                val t = max(1f, (s / 2).roundToInt().toFloat())
                c.drawRect(0f, 0f, w, s, p); c.drawRect(0f, h - s, w, h, p)
                c.drawRect(0f, s + 3, w, s + 3 + t, p); c.drawRect(0f, h - s - 3 - t, w, h - s - 3, p)
            }
            "plaque" -> for ((at, st) in listOf(i to line, s + 4 to thin)) {
                val k = minOf(18f, w / 8)
                c.drawPath(Path().apply {
                    moveTo(at + k, at); lineTo(w - at - k, at)
                    cubicTo(w - at - k * 0.2f, h * 0.18f, w - at - k * 0.9f, h * 0.42f, w - at, h / 2)
                    cubicTo(w - at - k * 0.9f, h * 0.58f, w - at - k * 0.2f, h * 0.82f, w - at - k, h - at)
                    lineTo(at + k, h - at)
                    cubicTo(at + k * 0.2f, h * 0.82f, at + k * 0.9f, h * 0.58f, at, h / 2)
                    cubicTo(at + k * 0.9f, h * 0.42f, at + k * 0.2f, h * 0.18f, at + k, at)
                    close()
                }, st)
            }
            "leaves" -> {
                val at = 6f
                c.drawRoundRect(at, at, w - at, h - at, 8f, 8f, thin)
                fun leaf(x: Float, y: Float, deg: Float) {
                    c.save(); c.translate(x, y); c.rotate(deg)
                    c.drawPath(Path().apply { moveTo(0f, 0f); quadTo(4.5f, -5f, 10f, 0f); quadTo(4.5f, 5f, 0f, 0f) }, solid)
                    c.restore()
                }
                val (nx, dx) = side(w - 2 * at - 24, 15f)
                val (ny, dy) = side(h - 2 * at - 24, 15f)
                for (n in 0..nx) { val x = at + 12 + n * dx; val a = if (n % 2 == 0) -35f else 35f; leaf(x - 4, at, a); leaf(w - x + 4, h - at, 180 + a) }
                for (n in 0..ny) { val y = at + 12 + n * dy; val a = if (n % 2 == 0) -35f else 35f; leaf(w - at, y - 4, 90 + a); leaf(at, h - y + 4, 270 + a) }
            }
            "stamp" -> {
                val (nx, dx) = side(w - 2 * i, 12f)
                val (ny, dy) = side(h - 2 * i, 12f)
                val edge = Path().apply { addRect(i, i, w - i, h - i, Path.Direction.CW) }
                val holes = Path()
                for (n in 0..nx) for (y in listOf(i, h - i)) holes.addCircle(i + n * dx, y, 3.5f, Path.Direction.CW)
                for (n in 1 until ny) for (x in listOf(i, w - i)) holes.addCircle(x, i + n * dy, 3.5f, Path.Direction.CW)
                edge.op(holes, Path.Op.DIFFERENCE)
                c.drawPath(edge, stroke(p, max(2f, s * 0.7f)))
                c.drawRect(10f, 10f, w - 10, h - 10, thin)
            }
            "checker" -> {
                val (nx, dx) = side(w, s + 1)
                val (ny, dy) = side(h, s + 1)
                for (x in 0 until nx) for (y in 0 until ny)
                    if ((x < 2 || y < 2 || x >= nx - 2 || y >= ny - 2) && (x + y) % 2 == 0)
                        c.drawRect((x * dx).roundToInt().toFloat(), (y * dy).roundToInt().toFloat(),
                            ((x + 1) * dx).roundToInt().toFloat(), ((y + 1) * dy).roundToInt().toFloat(), p)
            }
            "meander" -> {
                val (n, d) = side(w - 2, 16f)
                val key = stroke(p, 2f).apply { strokeJoin = Paint.Join.MITER; strokeCap = Paint.Cap.SQUARE }
                for (flip in listOf(false, true)) {
                    c.save()
                    if (flip) { c.translate(0f, h); c.scale(1f, -1f) }
                    c.drawPath(Path().apply {
                        moveTo(1f, 12f)
                        for (k in 0 until n) {
                            val x = 1 + k * d
                            lineTo(x, 1f); lineTo(x + d - 4, 1f); lineTo(x + d - 4, 8f); lineTo(x + d - 8, 8f); lineTo(x + d - 8, 5f)
                            moveTo(x, 12f); lineTo(x + d, 12f)
                        }
                        lineTo(w - 1, 1f)
                    }, key)
                    c.restore()
                }
                c.drawLine(1f, 1f, 1f, h - 1, key); c.drawLine(w - 1, 1f, w - 1, h - 1, key)
            }
            "rope" -> {
                val a = 3.5f
                val at = a + 1
                val (nx, dx) = side(w - 2 * at, 14f)
                val (ny, dy) = side(h - 2 * at, 14f)
                val st = stroke(p, 2f)
                for (sign in listOf(1f, -1f)) for (far in listOf(false, true)) {
                    c.drawPath(Path().apply {
                        val y = if (far) h - at else at
                        moveTo(at, y)
                        for (k in 0 until nx) quadTo(at + (k + 0.5f) * dx, y + sign * 2 * a * (if (k % 2 == 0) 1 else -1), at + (k + 1) * dx, y)
                    }, st)
                    c.drawPath(Path().apply {
                        val x = if (far) w - at else at
                        moveTo(x, at)
                        for (k in 0 until ny) quadTo(x + sign * 2 * a * (if (k % 2 == 0) 1 else -1), at + (k + 0.5f) * dy, x, at + (k + 1) * dy)
                    }, st)
                }
            }
            "bunting" -> {
                c.drawPath(Path().apply { moveTo(i, i); lineTo(i, h - i - r); quadTo(i, h - i, i + r, h - i); lineTo(w - i - r, h - i); quadTo(w - i, h - i, w - i, h - i - r); lineTo(w - i, i) }, line)
                c.drawLine(i, i, w - i, i, thin)
                val (n, d) = side(w - 2 * s, 18f)
                for (k in 0 until n) {
                    val x = s + k * d
                    c.drawPath(poly(x + 2, 1f, x + d - 2, 1f, x + d / 2, 14f), if (k % 2 == 0) solid else stroke(p, 1.5f))
                }
            }
            "lights" -> {
                val at = 6f
                c.drawRoundRect(at, at, w - at, h - at, r, r, thin)
                val (nx, dx) = side(w - 2 * at - 2 * r, 18f)
                val (ny, dy) = side(h - 2 * at - 2 * r, 18f)
                fun bulb(x: Float, y: Float, k: Int) = if (k % 2 == 0) c.drawCircle(x, y, 5f, solid) else {
                    c.drawCircle(x, y, 4f, stroke(p, 2f))
                }
                for (n in 0..nx) { bulb(at + r + n * dx, at, n); bulb(at + r + n * dx, h - at, n + 1) }
                for (n in 1 until ny) { bulb(at, at + r + n * dy, n); bulb(w - at, at + r + n * dy, n + 1) }
            }
            "hearts", "stars", "snow", "flowers", "paws" -> {
                val k = minOf(10f, h / 6)
                val g = 2 * k + 5
                val at = 4f
                c.drawLine(g, at, w - g, at, line); c.drawLine(g, h - at, w - g, h - at, line)
                c.drawLine(at, g, at, h - g, line); c.drawLine(w - at, g, w - at, h - g, line)
                for (x in listOf(k, w - k)) for (y in listOf(k, h - k)) {
                    if (style != "snow") c.drawPath(motif(style, x, y, k), solid)
                    else for (n in 0..5) {
                        c.save(); c.translate(x, y); c.rotate(60f * n + 30)
                        val fine = stroke(p, 1.6f)
                        c.drawLine(0f, 0f, k - 1, 0f, fine)
                        c.drawLine(k * 0.5f, 0f, k * 0.8f, k * 0.3f, fine); c.drawLine(k * 0.5f, 0f, k * 0.8f, -k * 0.3f, fine)
                        c.restore()
                    }
                }
            }
            "arrowl", "arrowr" -> {
                val t = minOf(h * 0.4f, w / 5)
                c.save()
                if (style == "arrowr") { c.translate(w, 0f); c.scale(-1f, 1f) }
                c.drawPath(poly(i, h / 2, t, i, w - i, i, w - i, h - i, t, h - i), line)
                c.drawPath(poly(t * 0.42f, h / 2, t, h * 0.24f, t, h * 0.76f), solid)
                c.restore()
            }
            "tag" -> {
                val t = minOf(h * 0.3f, w / 6)
                c.drawPath(poly(i, t, t, i, w - i, i, w - i, h - i, t, h - i, i, h - t), line)
                c.drawCircle(t * 0.75f, h / 2, minOf(6f, t / 3), line)
            }
            "bubble" -> {
                val foot = minOf(14f, h / 5)
                val body = Path().apply { addRoundRect(i, i, w - i, h - foot, r * 1.4f, r * 1.4f, Path.Direction.CW) }
                body.op(poly(w * 0.76f, h - foot - s, w * 0.76f + 20, h - foot - s, w * 0.76f + 20, h - i), Path.Op.UNION)
                c.drawPath(body, line)
            }
            "ribbon" -> {
                val e = minOf(22f, w / 8)
                val d = minOf(10f, h / 6)
                for (flip in listOf(false, true)) {
                    c.save()
                    if (flip) { c.translate(w, 0f); c.scale(-1f, 1f) }
                    c.drawPath(Path().apply {
                        moveTo(e, d + i); lineTo(i, d + i); lineTo(e * 0.45f, (h + d) / 2); lineTo(i, h - i); lineTo(e + d, h - i); lineTo(e + d, h - d)
                    }, line)
                    c.drawPath(poly(e, h - d - i, e + d, h - d - i, e + d, h - i), solid)
                    c.restore()
                }
                c.drawRect(e, i, w - e, h - d - i, line)
            }
            "truck" -> {
                val wheel = minOf(9f, h / 8)
                val cab = minOf(38f, w / 5)
                val floor = h - wheel - i
                c.drawRoundRect(i, i, w - cab, floor, 4f, 4f, line)
                c.drawPath(poly(w - cab, h * 0.28f, w - cab * 0.38f, h * 0.28f, w - i, h * 0.58f, w - i, floor, w - cab, floor), line)
                c.drawPath(poly(w - cab * 0.76f, h * 0.37f, w - cab * 0.43f, h * 0.37f, w - cab * 0.2f, h * 0.57f, w - cab * 0.76f, h * 0.57f), thin)
                for (x in listOf(w * 0.12f, w * 0.12f + 2.6f * wheel, w - cab * 0.5f)) c.drawCircle(x, h - wheel, wheel, solid)
            }
            "notebook" -> {
                val top = 8f
                c.drawRoundRect(i, top, w - i, h - i, r, r, line)
                val (n, d) = side(w - 2 * r - 12, 24f)
                for (k in 0..n) { val x = r + 6 + k * d; c.drawRoundRect(x - 3, 1f, x + 3, top + 7, 3f, 3f, stroke(p, 2f)) }
            }
            "film" -> {
                val t = minOf(14f, h / 5)
                val (n, d) = side(w - 6, 13f)
                for (y in listOf(0f, h - t)) c.drawPath(Path().apply {
                    fillType = Path.FillType.EVEN_ODD
                    addRect(0f, y, w, y + t, Path.Direction.CW)
                    for (k in 0 until n) addRoundRect(3 + k * d + d * 0.2f, y + t * 0.25f, 3 + k * d + d * 0.8f, y + t * 0.75f, 1.5f, 1.5f, Path.Direction.CW)
                }, solid)
                c.drawRect(0f, 0f, s, h, p); c.drawRect(w - s, 0f, w, h, p)
            }
            "plate" -> {
                c.drawRoundRect(i, i, w - i, h - i, r, r, line)
                corners(c, w, h) {
                    val a = r * 0.95f
                    c.drawCircle(a, a, 4.5f, stroke(p, 1.6f)); c.drawLine(a - 2.5f, a + 2.5f, a + 2.5f, a - 2.5f, stroke(p, 1.6f))
                }
            }
            "tech" -> {
                val k = minOf(16f, h / 4)
                c.drawPath(poly(i + k, i, w - i, i, w - i, h - i - k, w - i - k, h - i, i, h - i, i, i + k), line)
                for (flip in listOf(false, true)) {
                    c.save()
                    if (flip) { c.translate(w, h); c.scale(-1f, -1f) }
                    c.drawPath(poly(0f, 0f, k - 5, 0f, 0f, k - 5), solid)
                    for (n in 0..4) c.drawPath(poly(k + 10 + n * 8, s + 3, k + 14 + n * 8, s + 3, k + 10 + n * 8, s + 8, k + 6 + n * 8, s + 8), solid)
                    c.restore()
                }
            }
            else -> plain(c, w, h, 0f, s, p)
        }
    }

    fun line(c: Canvas, w: Float, h: Float, style: String, s: Float, p: Paint) {
        val y = h / 2
        val st = stroke(p, s)
        when (style) {
            "dash" -> { val (n, d) = side(w + 5, 14f); for (k in 0 until n) c.drawRect(k * d, 0f, k * d + d - 5, h, p) }
            "dots" -> { val (n, d) = side(w - s, 3f * s); for (k in 0..n) c.drawCircle(s / 2 + k * d, y, s / 2 + 0.3f, st.apply { this.style = Paint.Style.FILL }) }
            "wave" -> c.drawPath(Path().apply {
                val a = (h - s) / 2
                val waves = max(1, (w / 24).roundToInt())
                for (k in 0..w.toInt()) {
                    val yy = y - a * sin(2 * PI * waves * k / w).toFloat()
                    if (k == 0) moveTo(s / 2, yy) else lineTo(k.toFloat().coerceIn(s / 2, w - s / 2), yy)
                }
            }, st)
            "diamond" -> {
                val d = h / 2
                c.drawPath(Path().apply { moveTo(w / 2 - d, y); lineTo(w / 2, 0f); lineTo(w / 2 + d, y); lineTo(w / 2, h); close() },
                    Paint(p).apply { isAntiAlias = true })
                c.drawRect(0f, y - s / 2, w / 2 - d - 5, y + s / 2, p); c.drawRect(w / 2 + d + 5, y - s / 2, w, y + s / 2, p)
            }
            "swirl" -> {
                val a = (h - s) / 2
                c.drawCircle(w / 2, y, s, Paint(p).apply { isAntiAlias = true })
                for (side in listOf(-1f, 1f)) {
                    c.save(); c.translate(w / 2, y); c.scale(side, 1f)
                    c.drawPath(Path().apply {
                        moveTo(3 * s, 0f)
                        cubicTo(3 * s + a, -2.2f * a, 3 * s + 4 * a, -a, 3 * s + 3 * a, a * 0.5f)
                        cubicTo(3 * s + 2.4f * a, a * 1.3f, 3 * s + 1.4f * a, a * 0.4f, 3 * s + 2.2f * a, -a * 0.1f)
                        moveTo(3 * s + 3.3f * a, 0f)
                        cubicTo(3 * s + 5 * a, a * 1.6f, w / 4, a * 0.4f, w / 2 - s, 0f)
                    }, st)
                    c.restore()
                }
            }
            else -> c.drawRect(0f, 0f, w, h, p)
        }
    }
}
