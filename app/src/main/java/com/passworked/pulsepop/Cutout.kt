package com.passworked.pulsepop

import kotlin.math.*

/** A foreground silhouette, expressed as horizontal pixel runs at the measured surface depth. */
internal class Cutout(val label: Int, val tint: V, val vertices: List<V>,
                      val edges: List<V> = emptyList(), val estimated: Boolean = false) {
    // A direct controller shot must land on the same surface used by the white flash.
    // Defer building triangle references until the first ray passes the broad phase.
    private val faces by lazy(LazyThreadSafetyMode.NONE) {
        List(vertices.size / 3) { i -> Face(vertices[3*i],vertices[3*i+1],vertices[3*i+2]) }
    }
    fun intersect(ray: Ray, box: Candidate): Float? {
        val radius = box.size.maxAxis() + .035f
        val toItem = box.center - ray.origin
        val projection = toItem.dot(ray.dir)
        if (projection < -radius || (toItem-ray.dir*projection).length() > radius) return null
        return ray.nearest(faces,6f)
    }

    companion object {
        fun build(mask: Mask, rgb: IntArray, depth: FloatArray, lens: Lens, project: (V) -> V): Candidate? {
            val person = mask.label == PERSON
            if (rgb.size != 65536 || depth.size != 4096 || !lens.valid()) return null
            if (mask.pixels.size !in 26..(if (person) 65536 else 18000)) return null
            val far = if (person) 5f else 3.65f
            var x0 = 255; var x1 = 0; var y0 = 255; var y1 = 0
            var red = 0; var green = 0; var blue = 0
            val bits = BooleanArray(65536)
            val zSamples = FloatArray(mask.pixels.size)
            var count = 0
            for (i in mask.pixels) {
                if (i !in bits.indices) return null
                val x = i and 255
                val y = i shr 8
                x0 = min(x0,x); x1 = max(x1,x)
                y0 = min(y0,y); y1 = max(y1,y)
                bits[i] = true
                red += rgb[i] shr 16 and 255
                green += rgb[i] shr 8 and 255
                blue += rgb[i] and 255
                val distance = depth[(y/4)*64+x/4]
                if (distance in .24f..far) zSamples[count++] = distance
            }
            if (x1-x0 < 3 || y1-y0 < 3 || (!person && count < 10)) return null
            zSamples.sort(0,count)
            // Keep an actual segmented person visible during a stereo dropout. In this
            // case only range is estimated, never presence, identity or contour.
            val estimate = person && count < max(10,mask.pixels.size/25)
            val z = if (estimate) 2f else zSamples[count*2/5]
            val w = (x1-x0+1)*z/lens.fx
            val h = (y1-y0+1)*z/lens.fy
            if (person) {
                if (min(w,h) < .027f || max(w,h) < .075f) return null
            } else if (max(w,h) !in .032f.. .46f || min(w,h) < .014f) return null
            val middle = lens.unproject((x0+x1)*.5f,(y0+y1)*.5f,z)
            val center = project(middle)
            val tint = V(red.toFloat(),green.toFloat(),blue.toFloat()) / (mask.pixels.size * 255f)
            val vertices = ArrayList<V>()
            // Keep holes and concavities. The per-row surface follows valid local stereo depths.
            val slab = min(.075f, max(w,h)*.32f)
            fun point(x: Int, y: Int): V {
                // A single optical plane keeps the silhouette contiguous across
                // missing stereo samples on clothes and depth discontinuities.
                if (person) return project(lens.unproject(x-.5f,y-.5f,z-.012f))
                val measured = depth[(y/4).coerceIn(0,63)*64+(x/4).coerceIn(0,63)]
                val d = if (measured in .24f..far && abs(measured-z) <= slab) measured else z
                return project(lens.unproject(x-.5f,y-.5f,d-.004f))
            }
            for (y in y0..y1) {
                var x = x0
                while (x <= x1) {
                    if (!bits[y*256+x]) { x++; continue }
                    val start = x++
                    while (x <= x1 && bits[y*256+x]) x++
                    if (vertices.size >= 9216) return null
                    val a = point(start,y); val b = point(x,y)
                    val c = point(x,y+1); val d = point(start,y+1)
                    vertices.add(a); vertices.add(b); vertices.add(c)
                    vertices.add(c); vertices.add(d); vertices.add(a)
                }
            }
            val thickness = min(w,h).coerceIn(.035f,.13f)
            val edges = if (person) silhouetteEdges(bits,(z*1.35f/lens.fx).coerceIn(.003f,.035f),::point)
                else emptyList()
            return Candidate(center,V(max(w,.033f),max(h,.033f),thickness),
                Cutout(mask.label,tint,vertices,edges,estimate))
        }
    }
}

/** Clip real scanned triangles instead of flashing a solid bounding rectangle. */
internal fun surface(box: Candidate, faces: List<Face>, eye: V): List<V> {
    val result = ArrayList<V>()
    val r = box.size*.54f
    val center = box.center
    fun axis(p: V, k: Int) = when (k) { 0 -> p.x; 1 -> p.y; else -> p.z }
    val offset = (eye-center).unit()*.004f
    for (f in faces) {
        if (result.size >= 9180) break
        if (maxOf(f.a.y,f.b.y,f.c.y) < center.y-r.y || minOf(f.a.y,f.b.y,f.c.y)>center.y+r.y ||
            maxOf(f.a.x,f.b.x,f.c.x) < center.x-r.x || minOf(f.a.x,f.b.x,f.c.x)>center.x+r.x ||
            maxOf(f.a.z,f.b.z,f.c.z) < center.z-r.z || minOf(f.a.z,f.b.z,f.c.z)>center.z+r.z) continue
        var pts = listOf(f.a,f.b,f.c)
        for (plane in 0..5) {
            if (pts.size < 3) break
            val k = plane/2
            val sign = if (plane%2 == 0) -1f else 1f
            val clip = ArrayList<V>(8)
            var a = pts.last()
            fun dist(p: V) = sign*(axis(p,k)-axis(center,k))-axis(r,k)
            var da = dist(a)
            for (b in pts) {
                val db = dist(b)
                if ((da > 0) != (db > 0)) clip += a+(b-a)*(da/(da-db))
                if (db <= 0) clip += b
                a=b; da=db
            }
            pts = clip
        }
        for (i in 1 until pts.lastIndex) {
            result += pts[0]+offset; result += pts[i]+offset; result += pts[i+1]+offset
        }
    }
    return result
}
