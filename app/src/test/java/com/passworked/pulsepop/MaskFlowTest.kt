package com.passworked.pulsepop

import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskFlowTest {
    private val flow = MaskFlow()
    private val rgb = IntArray(256 * 256)
    private val z = FloatArray(64 * 64)
    private val texture = IntArray(24 * 24).also { pixels ->
        val random = Random(26)
        for (i in pixels.indices) pixels[i] = random.nextInt(0x1000000)
    }

    private fun clear() {
        rgb.fill(0x35313a)
        z.fill(1.45f)
    }

    private fun draw(x: Int, y: Int, label: Int = 8, distance: Float = 1f,
                     blank: Boolean = false, size: Int = 24): Mask {
        val pixels = ArrayList<Int>()
        for (v in 0 until size) for (u in 0 until size) {
            if (size == 24 && u in 8..15 && v in 8..15) continue
            val p = (y+v)*256 + x+u
            rgb[p] = if (blank) 0xffa500 else texture[v*24+u]
            z[(y+v)/4*64+(x+u)/4] = distance
            pixels.add(p)
        }
        return Mask(pixels.toIntArray(), label, .95f)
    }

    private fun update(vararg detected: Mask) = flow.update(rgb, z, detected.toList())

    @Test fun translatesOriginalSilhouetteAndExpiresAfterTwoMisses() {
        clear()
        val raw = draw(100, 120)
        assertSame(raw, update(raw).single())
        // Simulate a camera and detector that reuse their output buffers.
        raw.pixels.fill(0)
        for (i in 1..2) {
            clear()
            val expected = draw(100 + 5*i, 120 - 3*i)
            val mask = update().single()
            assertArrayEquals(expected.pixels, mask.pixels)
            assertEquals(8, mask.label)
            assertTrue(mask.confidence in 0f.. .94f)
            assertTrue((120 - 3*i + 12)*256 + 100 + 5*i + 12 !in mask.pixels)
        }
        assertTrue(update().isEmpty())
        assertTrue(update().isEmpty())
    }

    @Test fun detectorRefreshWinsOverPredictionAndRenewsLifetime() {
        clear()
        val first = draw(64, 64, label = -2)
        update(first)
        assertEquals(-2, update().single().label)
        clear()
        val labeled = draw(67, 65, label = 41)
        assertSame(labeled, update(labeled, labeled.copy(label = -1)).single())
        assertEquals(41, update().single().label)
        assertEquals(41, update().single().label)
        assertTrue(update().isEmpty())
    }

    @Test fun rejectsTexturelessAndAmbiguousMatches() {
        clear()
        val blank = draw(80, 80, blank = true)
        assertSame(blank, update(blank).single())
        assertTrue(update().isEmpty())
        clear()
        update(draw(120, 90, size = 10))
        clear()
        draw(112, 90, size = 10)
        draw(128, 90, size = 10)
        assertTrue(update().isEmpty())
    }

    @Test fun rejectsDepthDisagreementAndOcclusionAndDoesNotResurrectOldTrack() {
        for (distance in listOf(.54f, 1.8f, 0f, Float.NaN, Float.POSITIVE_INFINITY)) {
            clear()
            update(draw(92, 96))
            clear()
            draw(92, 96, distance = distance)
            assertTrue(update().isEmpty())
            draw(92, 96)
            assertTrue(update().isEmpty())
        }
        clear()
        update(draw(92, 96))
        for (v in 96..119) for (u in 92..105) rgb[v*256+u] = 0xffffff
        assertTrue(update().isEmpty())
    }

    @Test fun preservesSeparateItemsOfSameClassAndPrioritizesCurrentDetections() {
        clear()
        update(draw(36, 100), draw(149, 100))
        clear()
        val moved = draw(32, 106)
        val fresh = draw(150, 96)
        val result = update(fresh)
        assertEquals(2, result.size)
        assertSame(fresh, result[0])
        assertArrayEquals(moved.pixels, result[1].pixels)
        assertTrue(result[0].pixels.toSet().intersect(result[1].pixels.toSet()).isEmpty())
    }

    @Test fun avoidsRowWrapAndForgetsTrackingAfterInvalidFrames() {
        clear()
        update(draw(0, 100))
        clear()
        draw(232, 99)
        assertTrue(update().isEmpty())
        update(draw(120, 80))
        assertTrue(flow.update(rgb, FloatArray(0), emptyList()).isEmpty())
        assertTrue(update().isEmpty())
    }

    @Test fun capsCrowdedFramesAndDoesNotReturnOverlappingPixels() {
        clear()
        val masks = List(8) { draw(4+30*it, 44, it) }
        val result = flow.update(rgb, z, listOf(masks.first()) + masks)
        assertEquals((0..5).toList(), result.map { it.label })
        val seen = HashSet<Int>()
        assertTrue(result.all { mask -> mask.pixels.all { seen.add(it) } })
        assertEquals(6, update().size)
    }
}
