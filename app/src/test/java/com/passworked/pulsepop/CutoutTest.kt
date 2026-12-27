package com.passworked.pulsepop

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CutoutTest {
    private val lens = Lens(160f, 180f, 128f, 128f)
    private val rgb = IntArray(256 * 256) { 0x00ffff }
    private val depth = FloatArray(64 * 64) { 1f }
    private val zero = V(0f, 0f, 0f)

    private fun mask(xs: IntRange, ys: IntRange, include: (Int, Int) -> Boolean = { _, _ -> true }): Mask {
        val pixels = ys.flatMap { y -> xs.filter { x -> include(x, y) }.map { x -> 256 * y + x } }
        return Mask(pixels.toIntArray(), 7, .9f)
    }

    private fun triangles(vertices: List<V>): List<Face> {
        assertEquals(0, vertices.size % 3)
        assertTrue(vertices.all { it.finite() })
        return vertices.chunked(3) { Face(it[0], it[1], it[2]) }
    }

    @Test fun projectedTrianglesCoverTheSilhouetteButLeaveHoleAndNotchEmpty() {
        fun foreground(x: Int, y: Int) = x in 117..138 && y in 118..137 &&
            !(x in 124..130 && y in 123..131) && !(x >= 134 && y <= 125)
        val shape = mask(117..138, 118..137, ::foreground)
        for (pixel in shape.pixels) rgb[pixel] = 0xcc6633
        val cutout = Cutout.build(shape, rgb, depth, lens) { it }!!.cutout!!
        assertEquals(7, cutout.label)
        assertTrue((cutout.tint - V(.8f, .4f, .2f)).length() < .00001f)
        val faces = triangles(cutout.vertices)
        // Reproject every pixel centre, including the empty border around the mask.
        for (y in 117..138) for (x in 116..139) {
            val ray = Ray(zero, lens.unproject(x.toFloat(), y.toFloat(), 1f).unit())
            assertEquals("pixel ($x,$y)", foreground(x, y), ray.nearest(faces) != null)
        }
    }

    @Test fun appliesCameraPoseAndIndependentFocalLengthsToMeasuredSurface() {
        val shape = mask(118..137, 119..136)
        depth.fill(1.2f)
        fun world(v: V) = V(2f + v.z, .7f + v.y, -.5f - v.x)
        val item = Cutout.build(shape, rgb, depth, lens, ::world)!!
        val expected = world(lens.unproject(127.5f, 127.5f, 1.2f))
        assertTrue((item.center - expected).length() < .00001f)
        assertEquals(.15f, item.size.x, .00001f)
        assertEquals(.12f, item.size.y, .00001f)
        val vertices = item.cutout!!.vertices
        assertTrue(vertices.isNotEmpty())
        assertTrue(vertices.all { abs(it.x - .804f) < .00001f })
        val corner = world(lens.unproject(117.5f, 118.5f, 1.196f))
        assertTrue(vertices.any { (it - corner).length() < .00001f })
    }

    @Test fun missingOutOfRangeOrInsufficientDepthCannotCreateCutout() {
        val shape = mask(119..140, 119..140)
        for (d in listOf(0f, -.7f, Float.NaN, Float.POSITIVE_INFINITY, .21f, 3.9f)) {
            depth.fill(d)
            assertNull(Cutout.build(shape, rgb, depth, lens) { it })
        }
        depth.fill(0f)
        depth[29 * 64 + 29] = 1f // Only the corner pixel (119,119) has valid depth.
        assertNull(Cutout.build(shape, rgb, depth, lens) { it })
    }

    @Test fun followsLocalDepthWithoutStretchingToDistantBackgroundOrInvalidSamples() {
        val shape = mask(120..143, 120..139)
        depth[30 * 64 + 30] = 1.022f
        depth[31 * 64 + 30] = 2.4f
        depth[32 * 64 + 30] = Float.NaN
        depth[33 * 64 + 30] = 0f
        val item = Cutout.build(shape, rgb, depth, lens) { it }!!
        assertEquals(-1f, item.center.z, .00001f)
        val vertices = item.cutout!!.vertices
        assertTrue(vertices.any { abs(it.z + 1.018f) < .00001f })
        assertTrue(vertices.any { abs(it.z + .996f) < .00001f })
        assertTrue(vertices.all { it.finite() && it.z in -1.019f..-.995f })
    }

    @Test fun rejectsTinyOversizedAndExcessivelyFragmentedMasks() {
        val tiny = mask(0..4, 0..4)
        val narrow = mask(110..111, 110..129)
        val oversized = mask(40..123, 110..119)
        val checkerboard = mask(100..159, 100..159) { x, y -> (x + y) % 2 == 0 }
        for (shape in listOf(tiny, narrow, oversized, checkerboard)) {
            assertNull(Cutout.build(shape, rgb, depth, lens) { it })
        }
    }

    @Test fun surfaceClipsAcrossAllSixPlanesAndPreservesAreaAndWinding() {
        val center = V(.3f, -.1f, -1.4f)
        val box = Candidate(center, V(.2f, .2f, .2f))
        val axes = listOf(V(1f, 0f, 0f), UP, V(0f, 0f, 1f))
        for (k in axes.indices) {
            val u = axes[k]
            val v = axes[(k + 1) % 3]
            val normal = u.cross(v)
            // No original vertex lies inside the box. Clipping must introduce all four corners.
            val source = Face(center - u - v, center + u - v, center + v)
            val vertices = surface(box, listOf(source), center + normal)
            val clipped = triangles(vertices)
            var area = 0f
            for (f in clipped) {
                val signed = (f.b - f.a).cross(f.c - f.a).dot(normal) * .5f
                assertTrue(signed > 0f)
                area += signed
            }
            assertEquals(.216f * .216f, area, .00001f)
            for (p in vertices) {
                val delta = p - center
                assertTrue(abs(delta.dot(u)) <= .10801f)
                assertTrue(abs(delta.dot(v)) <= .10801f)
                assertEquals(.004f, delta.dot(normal), .00001f)
            }
        }
    }

    @Test fun overlappingBoundsWithoutTriangleIntersectionProduceNoSurface() {
        val box = Candidate(zero, V(.2f, .2f, .2f))
        val miss = Face(V(.1f, .4f, 0f), V(.4f, .1f, 0f), V(.5f, .4f, 0f))
        val far = Face(V(0f, 0f, 1f), V(1f, 0f, 1f), V(0f, 1f, 1f))
        assertTrue(surface(box, listOf(miss, far), UP).isEmpty())
        assertTrue(surface(box, emptyList(), UP).isEmpty())
    }

    @Test fun denseSurfaceStaysWithinVertexBudgetWithoutTruncatingATriangle() {
        val box = Candidate(zero, V(.2f, .2f, .2f))
        val face = Face(zero, V(.02f, 0f, 0f), V(0f, 0f, .03f))
        val vertices = surface(box, List(4000) { face }, UP)
        assertTrue(vertices.size in 3..9216)
        assertEquals(0, vertices.size % 3)
        assertTrue(vertices.all { abs(it.y - .004f) < .00001f })
    }
}
