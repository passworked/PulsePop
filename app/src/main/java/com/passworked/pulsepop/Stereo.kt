package com.passworked.pulsepop

import kotlin.math.*

/** Rectified 256×256 RGB, optical Z sampled at (16x+8,16y+8) metres in the left image.
 * The signed disparity-to-depth scale is estimated afresh, never assumed or cached.
 */
internal object Stereo {
    private const val W = 256
    private const val RANGE = 96
    private val taps = intArrayOf(0, -2, 2, -2*W, 2*W)

    fun densify(left: IntArray, right: IntArray, z: FloatArray): FloatArray {
        val out = FloatArray(64*64)
        if (left.size != W*W || right.size != W*W || z.size != 256 ||
            z.none { it in .2f..4f }) return out

        val a = Image(left)
        val b = Image(right)
        val search = Matcher()
        val k = search.calibrate(a, b, z)
        val low = max(1, floor(abs(k)/4f).toInt() - 1)
        val high = min(RANGE, ceil(abs(k)/.2f).toInt() + 1)
        val lo = if (k > 0f) low else -high
        val hi = if (k > 0f) high else -low
        val disparity = FloatArray(out.size)
        for (j in out.indices) {
            val x = (j%64)*4 + 2
            val y = (j/64)*4 + 2
            val p = y*W+x
            val prior = interpolate(left,z,x,y)
            out[j] = prior
            if (k == 0f) continue
            val d = search.match(a,b,p,lo,hi)
            if (d == 0f || k/d !in .2f..4f) continue
            // Only allow a stereo match to contradict sparse depth if it also
            // matches back to the left. Reject occluded or ambiguous surfaces.
            if (prior <= 0f || abs(d-k/prior) > .6f) {
                val back = search.match(b,a,p-d.roundToInt(),-hi,-lo)
                if (back == 0f || abs(back+d) > 1f) continue
            }
            disparity[j] = d
        }
        if (k == 0f) return out
        // An isolated disparity spike should not produce a tiny target.
        for (j in 65 until out.size-65) {
            val d = disparity[j]
            if (d == 0f || j%64 == 0 || j%64 == 63) continue
            val prior = out[j]
            if (prior > 0f && abs(d - k/prior) < .48f) continue
            var support = 0
            val tolerance = max(.85f, abs(d)*.07f)
            for (row in -1..1) for (col in -1..1) {
                if (abs(disparity[j+64*row+col]-d) <= tolerance) support++
            }
            if (support >= 3) out[j] = k/d
        }
        return out
    }

    /** Bilinear inverse depth on smooth patches. Select a nearby, similar
     * colour sample at a depth edge instead of creating a sloping bridge.
     */
    private fun interpolate(left: IntArray, z: FloatArray, x: Int, y: Int): Float {
        val x0 = (x-8) shr 4
        val y0 = (y-8) shr 4
        val a = left[y*W+x]
        var best = 0f
        var weight = 0f
        var sum = 0f
        var inverse = 0f
        var near = 4f
        var far = 0f
        for (v in max(0,y0)..min(15,y0+1)) for (u in max(0,x0)..min(15,x0+1)) {
            val d = z[v*16+u]
            if (d !in .2f..4f) continue
            val sx = 16*u+8
            val sy = 16*v+8
            val b = left[sy*W+sx]
            val delta = abs((a shr 16 and 255)-(b shr 16 and 255)) +
                abs((a shr 8 and 255)-(b shr 8 and 255)) + abs((a and 255)-(b and 255))
            val w = (16-abs(sx-x))*(16-abs(sy-y)).toFloat()
            val vote = w/(1f+delta*delta/4900f)
            if (vote > weight) { weight = vote; best = d }
            near = min(near,d)
            far = max(far,d)
            sum += w
            inverse += w/d
        }
        if (sum == 0f) return 0f
        return if (far-near > max(.065f,.08f*near)) best else sum/inverse
    }

    private class Image(rgb: IntArray) {
        val grey = IntArray(W*W)
        val census = IntArray(W*W)
        init {
            for (i in rgb.indices) {
                val c = rgb[i]
                grey[i] = ((c shr 16 and 255) + 2*(c shr 8 and 255) + (c and 255)) shr 2
            }
            // All query rows, including the reverse pass and support taps, are even.
            for (y in 2..252 step 2) for (x in 2..253) {
                val i = y*W+x
                val g = grey[i]
                var bits = 0
                for (r in -2..2) {
                    val row = i+r*W
                    for (s in -2..2) bits = (bits shl 1) or ((grey[row+s]-g) ushr 31)
                }
                census[i] = bits
            }
        }
    }

    private class Matcher {
        private val costs = IntArray(2*RANGE+1)

        // For rectified cameras d = k/Z. Fit k from real depth anchors, using
        // a median to reject mismatches and a trimmed least-squares refinement.
        fun calibrate(a: Image, b: Image, z: FloatArray): Float {
            val scales = FloatArray(z.size)
            val estimates = FloatArray(z.size)
            var n = 0
            for (j in z.indices) {
                if (z[j] !in .2f..4f) continue
                val p = (j/16*16+8)*W + j%16*16+8
                val d = match(a,b,p,-RANGE,RANGE)
                if (abs(d) < .9f) continue
                estimates[j] = d
                scales[n++] = d*z[j]
            }
            if (n < 5) return 0f
            scales.sort(0,n)
            val middle = scales[n/2]
            var numerator = 0f
            var denominator = 0f
            var kept = 0
            for (j in estimates.indices) {
                val d = estimates[j]
                if (d == 0f || abs(d-middle/z[j]) > max(.8f,.09f*abs(d))) continue
                numerator += d/z[j]
                denominator += 1f/(z[j]*z[j])
                kept++
            }
            return if (kept >= 5 && kept*2 >= n) numerator/denominator else 0f
        }

        /** 5×5 Census plus truncated intensity differences at five support points.
         * Return zero for weak, periodic, or invalid correspondences.
         */
        fun match(a: Image, b: Image, p: Int, lo: Int, hi: Int): Float {
            val x = p and 255
            if (x !in 4..251 || (p shr 8) !in 4..250) return 0f
            val start = max(lo,x-251)
            val end = min(hi,x-4)
            if (end-start < 3) return 0f
            var minCost = Int.MAX_VALUE
            var winner = 0
            for (d in start..end) {
                var cost = 0
                for (tap in taps) {
                    val u = p+tap
                    val v = u-d
                    cost += Integer.bitCount(a.census[u] xor b.census[v]) * 2 +
                        min(20,abs(a.grey[u]-b.grey[v]) shr 2)
                }
                costs[d+RANGE] = cost
                if (cost < minCost) { winner = d; minCost = cost }
            }
            if (winner == 0 || minCost > 96) return 0f
            val reject = minCost + max(6,minCost/6)
            for (d in start..end) {
                if (abs(d-winner) > 1 && costs[d+RANGE] <= reject) return 0f
            }
            if (minCost == 0 || winner == start || winner == end) return winner.toFloat()
            val l = costs[winner+RANGE-1] - minCost
            val r = costs[winner+RANGE+1] - minCost
            if (l+r < 4) return 0f
            return winner + .5f*(l-r)/(l+r)
        }
    }
}
