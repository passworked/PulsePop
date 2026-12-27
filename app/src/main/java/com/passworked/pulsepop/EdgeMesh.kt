package com.passworked.pulsepop

private const val SIDE = 256
private const val QUAD_LIMIT = 9216 / 6

/**
 * Visit straight runs of exposed pixel sides. "inward" is the signed direction along
 * the other axis. Opposite-facing edges that meet diagonally are separate runs.
 */
private inline fun visitEdges(
    bits: BooleanArray,
    visit: (vertical: Boolean, line: Int, start: Int, end: Int, inward: Int) -> Unit
) {
    for (axis in 0..1) {
        val vertical = axis == 1
        val along = if (vertical) SIDE else 1
        val across = if (vertical) 1 else SIDE
        for (line in 0..SIDE) {
            var start = 0
            var inward = 0
            for (u in 0..SIDE) {
                val i = line * across + u * along
                val before = u < SIDE && line > 0 && bits[i - across]
                val after = u < SIDE && line < SIDE && bits[i]
                val side = when {
                    before == after -> 0
                    after -> 1
                    else -> -1
                }
                // Reproject at least every eight pixels to follow local changes in depth.
                if (side == inward && (inward == 0 || u - start < 8)) continue
                if (inward != 0) visit(vertical, line, start, u, inward)
                start = u
                inward = side
            }
        }
    }
}

/** Opaque, inward-facing strokes for a 256² mask. Coordinates passed to point are pixel corners. */
internal fun silhouetteEdges(
    bits: BooleanArray,
    width: Float = .004f,
    point: (Int, Int) -> V
): List<V> {
    if (bits.size != SIDE * SIDE || !width.isFinite() || width <= 0f) return emptyList()
    var runs = 0
    visitEdges(bits) { _, _, _, _, _ -> runs++ }
    if (runs == 0) return emptyList()
    val budget = minOf(QUAD_LIMIT, runs)
    val out = ArrayList<V>(budget * 6)

    // A very noisy boundary may exceed the GPU budget. Omit pieces evenly across the
    // silhouette instead of truncating one side or drawing bridges over missing pixels.
    var phase = 0
    visitEdges(bits) { vertical, line, start, end, inward ->
        phase += budget
        if (phase < runs) return@visitEdges
        phase -= runs

        fun at(u: Int, v: Int): V = if (vertical) point(v, u) else point(u, v)
        val a = at(start, line)
        val b = at(end, line)
        if (!a.finite() || !b.finite()) return@visitEdges
        var c = b
        var d = a
        var edge = line
        while (edge + inward in 0..SIDE) {
            // The whole strip must be foreground. Even a wide stroke cannot bleed
            // through a one-pixel limb or fill the space between arm and torso.
            val row = if (inward > 0) edge else edge - 1
            var u = start
            while (u < end && bits[if (vertical) u * SIDE + row else row * SIDE + u]) u++
            if (u < end) break
            edge += inward
            val da = at(start, edge) - a
            val db = at(end, edge) - b
            if (!da.finite() || !db.finite()) return@visitEdges
            val lenA = da.length()
            val lenB = db.length()
            d = if (lenA > width) a + da * (width / lenA) else a + da
            c = if (lenB > width) b + db * (width / lenB) else b + db
            if (lenA >= width && lenB >= width) break
        }
        if (vertical == (inward > 0)) {
            out.add(a); out.add(b); out.add(c)
            out.add(c); out.add(d); out.add(a)
        } else {
            out.add(a); out.add(d); out.add(c)
            out.add(c); out.add(b); out.add(a)
        }
    }
    return out
}
