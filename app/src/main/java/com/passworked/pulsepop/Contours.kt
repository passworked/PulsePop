package com.passworked.pulsepop

import kotlin.math.*

/** Closed high-contrast islands complement category masks and horizontal-support detection.
 * Reject unbounded regions, holes with no distance evidence and flat painted details.
 */
internal object Contours {
    private const val W = 128
    private const val N = W*W
    private val links = intArrayOf(1,-1,W,-W)
    private fun contrast(a: Int,b: Int) =
        abs((a shr 16 and 255)-(b shr 16 and 255))+
        abs((a shr 8 and 255)-(b shr 8 and 255))+abs((a and 255)-(b and 255))

    fun find(rgb: IntArray, depth: FloatArray): List<Mask> {
        if (rgb.size != 256*256 || depth.size != 64*64) return emptyList()
        val colors = IntArray(N)
        val z = FloatArray(N)
        for (i in 0 until N) {
            val x = i%W
            val y = i/W
            val k = y*512+x*2
            val a = rgb[k]; val b = rgb[k+1]; val c = rgb[k+256]; val d = rgb[k+257]
            fun average(shift: Int) = (((a shr shift and 255)+(b shr shift and 255)+
                (c shr shift and 255)+(d shr shift and 255))/4) shl shift
            colors[i] = average(16) or average(8) or average(0)
            z[i] = depth[(y/2)*64+x/2]
        }
        val queue = IntArray(N)
        val marks = IntArray(N)
        val candidates = ArrayList<Mask>()
        for (seed in 0 until N) {
            if (marks[seed]!=0) continue
            val id = seed+1
            queue[0] = seed
            marks[seed] = id
            var n = 1
            var head = 0
            var x0=W; var y0=W; var x1=0; var y1=0
            var valid=0
            var foreground=0
            var behind=0
            var edges=0
            var boundary=0
            var dropSides=0
            while (head < n) {
                val i = queue[head++]
                val x = i%W
                val y = i/W
                if (z[i] in .24f..2.4f) valid++
                x0=min(x0,x); x1=max(x1,x); y0=min(y0,y); y1=max(y1,y)
                for (l in links.indices) {
                    val j = i+links[l]
                    if (j !in 0 until N || abs(j%W-x)>1 || marks[j]==id) continue
                    val diff = contrast(colors[i],colors[j])
                    val split = z[j]>0 && z[i]>0 && abs(z[j]-z[i]) > .052f + z[i]*.035f
                    if (marks[j]==0 && diff<42 && !split) {
                        queue[n++] = j
                        marks[j]=id
                    } else {
                        boundary++
                        if (diff>44) edges++
                        // Measure outside the silhouette, across one stereo sampling footprint.
                        val k = i+links[l]*4
                        if (k !in 0 until N || abs(k%W-x)>4 || z[k]<=0 || z[i]<=0) continue
                        val height = z[k]-z[i]
                        if (height>.025f+.016f*z[i]) {
                            foreground++
                            dropSides = dropSides or (1 shl l)
                        } else if (height < -.055f) behind++
                    }
                }
            }
            val w=x1-x0+1; val h=y1-y0+1
            if (x0<=1 || x1>=W-2 || y0<=1 || y1>=W-2 ||
                n !in 30..3100 || w !in 5..76 || h !in 5..76 ||
                n < w*h*.35f || max(w,h)>min(w,h)*4 || valid<n*.30f ||
                edges<boundary*.30f || boundary>(w+h)*5 ||
                Integer.bitCount(dropSides)<2 || foreground < max(5,boundary/10) ||
                behind>foreground*2) continue
            val pixels = IntArray(n*4)
            for (j in 0 until n) {
                val k = (queue[j]/W)*512+(queue[j]%W)*2
                pixels[4*j] = k; pixels[4*j+1] = k+1
                pixels[4*j+2] = k+256; pixels[4*j+3] = k+257
            }
            val quality = (foreground+edges)/(2f*boundary)
            candidates += Mask(pixels,-2,quality)
        }
        return candidates.sortedByDescending { it.confidence }.take(6)
    }
}
