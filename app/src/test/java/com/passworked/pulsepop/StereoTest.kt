package com.passworked.pulsepop

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StereoTest {
    private val noise = Random(42)
    private val left = IntArray(256*256) { noise.nextInt(0x1000000) }
    private val right = IntArray(left.size)

    // The 14-pixel foreground strip sits entirely between depth anchors x=120 and x=136.
    private fun scene(background: Int, foreground: Int) {
        for (y in 0..255) for (x in 0..255) {
            if (x-background in 0..255) right[y*256+x-background] = left[y*256+x]
        }
        for (y in 98..148) for (x in 121..134) right[y*256+x-foreground] = left[y*256+x]
    }

    @Test fun recoversUnsampledForegroundWithMeasuredScaleAndOutlierAnchors() {
        scene(8,12)
        val z = FloatArray(256) { if (it % 9 == 0) 2.6f else 1.5f }
        val out = Stereo.densify(left,right,z)
        assertEquals(4096,out.size)
        assertEquals(1.5f,out[30*64+24],.015f)
        for (i in 27..34) assertEquals(1f,out[i*64+31],.015f)
        assertTrue(out.all { it.isFinite() && it >= 0f })
    }

    @Test fun scaleFollowsSparseInputAndCanUseOppositeDisparitySign() {
        scene(-6,-12)
        val a = Stereo.densify(left,right,FloatArray(256) { 1.8f })
        val b = Stereo.densify(left,right,FloatArray(256) { 1.2f })
        assertEquals(.9f,a[30*64+32],.015f)
        assertEquals(.6f,b[30*64+32],.015f)
    }

    @Test fun ambiguousTextureUsesOnlyLocalSparseInverseDepth() {
        val flat = IntArray(256*256) { 0x888888 }
        val z = FloatArray(256) { if (it%16 < 8) 1f else 1.04f }
        val out = Stereo.densify(flat,flat,z)
        // u=126 is 6/16 of the way between the two source columns.
        assertEquals(1f / (.625f + .375f/1.04f), out[32*64+31], .0001f)
        val sparse = FloatArray(256)
        sparse[0] = .72f
        val partial = Stereo.densify(flat,flat,sparse)
        assertEquals(.72f,partial[0],.0001f)
        assertEquals(0f,partial.last(),0f)
    }

    @Test fun rejectsUnscaledStereoInvalidDepthAndWrongBufferSizes() {
        scene(10,15)
        val invalid = FloatArray(256) { if (it%2 == 0) Float.NaN else 0f }
        assertTrue(Stereo.densify(left,right,invalid).all { it == 0f })
        assertTrue(Stereo.densify(left,IntArray(1),FloatArray(256) { 1f }).all { it == 0f })
        assertTrue(Stereo.densify(left,right,FloatArray(64) { 1f }).all { it == 0f })
    }
}
