package com.passworked.pulsepop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContoursTest {
    private val rgb = IntArray(256 * 256)
    private val depth = FloatArray(64 * 64)
    private val paint = 0xf69f21
    private val desk = 0x1a3150

    // Sample the same silhouette at the colour and stereo resolutions.
    private fun frame(shape: (Int, Int) -> Boolean) {
        for (i in rgb.indices) rgb[i] = if (shape(i % 256, i / 256)) paint else desk
        for (i in depth.indices) {
            depth[i] = if (shape(i % 64 * 4 + 2, i / 64 * 4 + 2)) .78f else 1.04f
        }
    }

    private fun mug(x: Int, y: Int): Boolean {
        val body = x in 84..123 && y in 96..143 && !(x < 92 && y >= 136)
        val handle = x in 124..143 && y in 104..131 && !(x in 128..135 && y in 112..123)
        return body || handle
    }

    @Test fun mugRetainsItsHandleHoleAndConcaveOutlineThroughProjection() {
        frame(::mug)
        val mask = Contours.find(rgb, depth).single()
        assertEquals(-2, mask.label)
        assertTrue(mask.confidence.isFinite() && mask.confidence > 0f)
        val expected = rgb.indices.filter { mug(it % 256, it / 256) }.toSet()
        assertEquals(expected.size, mask.pixels.size)
        assertEquals(expected, mask.pixels.toSet())

        val lens = Lens(180f, 180f, 128f, 128f)
        val cutout = Cutout.build(mask, rgb, depth, lens) { it }!!.cutout!!
        val faces = cutout.vertices.chunked(3) { Face(it[0], it[1], it[2]) }
        fun covered(x: Float, y: Float): Boolean {
            val ray = Ray(V(0f, 0f, 0f), lens.unproject(x, y, 1f).unit())
            return ray.nearest(faces) != null
        }
        assertTrue(covered(100f, 120f))
        assertTrue(covered(140f, 117f))
        assertTrue(!covered(132f, 117f))
        assertTrue(!covered(87f, 140f))
        assertTrue(!covered(135f, 99f))
    }

    @Test fun curvedRingWithStereoDropoutsStillMatchesForeground() {
        fun ring(x: Int, y: Int): Boolean {
            val squared = (x - 109) * (x - 109) + (y - 143) * (y - 143)
            return squared in 11*11..24*24
        }
        frame(::ring)
        for (i in depth.indices step 11) depth[i] = 0f
        val shape = Contours.find(rgb, depth).maxBy { it.pixels.size }
        val intersection = shape.pixels.count { ring(it % 256, it / 256) }
        val union = rgb.count { it == paint } + shape.pixels.size - intersection
        val iou = intersection.toFloat() / union
        assertTrue("ring IoU=$iou", iou > .70f)
        assertTrue(143 * 256 + 109 !in shape.pixels)
    }

    @Test fun paintRecessesAndUnknownDepthDoNotBecomeObjects() {
        frame(::mug)
        for (i in depth.indices) depth[i] = 1.0f + (i % 7) * .002f
        assertTrue(Contours.find(rgb, depth).isEmpty())
        frame(::mug)
        for (i in depth.indices) depth[i] = if (depth[i] < .9f) 1.15f else .85f
        assertTrue(Contours.find(rgb, depth).isEmpty())
        for (missing in listOf(0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            depth.fill(missing)
            assertTrue(Contours.find(rgb, depth).isEmpty())
        }
    }

    @Test fun singleDepthStepOrDepthAloneCannotConfirmAnIsland() {
        frame { x, y -> x in 88..119 && y in 100..135 }
        for (i in depth.indices) depth[i] = if (i % 64 < 30) .8f else 1f
        assertTrue(Contours.find(rgb, depth).isEmpty())
        frame(::mug)
        rgb.fill(desk)
        assertTrue(Contours.find(rgb, depth).isEmpty())
    }

    @Test fun rejectsAllFourFrameEdgesAndKeepsInteriorObject() {
        frame { x, y ->
            val side = (x < 24 || x >= 232) && y in 112..143
            val end = (y < 24 || y >= 232) && x in 112..143
            side || end || (x in 112..143 && y in 112..143)
        }
        val item = Contours.find(rgb, depth).single()
        assertEquals(32 * 32, item.pixels.size)
        assertTrue(item.pixels.all { it % 256 in 112..143 && it / 256 in 112..143 })
    }

    @Test fun rejectsSpecksAndStripsAndBoundsCrowdedScene() {
        frame { x, y -> (x in 24..31 && y in 24..31) || (x in 88..183 && y in 152..163) }
        assertTrue(Contours.find(rgb, depth).isEmpty())
        frame { x, y -> x % 64 in 20..39 && (y in 40..59 || y in 136..155) }
        val masks = Contours.find(rgb, depth)
        assertEquals(6, masks.size)
        assertTrue(masks.zipWithNext().all { (a, b) -> a.confidence >= b.confidence })
        val seen = HashSet<Int>()
        for (mask in masks) {
            assertEquals(400, mask.pixels.size)
            assertTrue(mask.pixels.all { it in rgb.indices && rgb[it] == paint && seen.add(it) })
        }
    }
}
