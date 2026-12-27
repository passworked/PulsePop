package com.passworked.pulsepop

import kotlin.math.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DepthMasksTest {
    private val up = V(.1f,.55f,.83f).unit()
    private val fx = 167f
    private val fy = 157f
    private val cx = 126f
    private val cy = 125f
    private val rgb = IntArray(256*256)
    private val depth = FloatArray(64*64)

    // Generate aligned optical-axis depths, using the actual tilted, rolled gravity basis.
    private fun frame(height: (Int,Int) -> Float, color: (Int,Int) -> Int) {
        for (i in rgb.indices) rgb[i] = color(i%256, i/256)
        for (i in depth.indices) {
            val x = i%64*4+2
            val y = i/64*4+2
            val ray = V((x-cx)/fx, (cy-y)/fy, -1f)
            depth[i] = (height(x,y)-.75f) / ray.dot(up)
        }
    }
    private fun find() = DepthMasks.find(rgb,depth,fx,fy,cx,cy,up)
    private fun circle(x: Int, y: Int) = (x-100)*(x-100)+(y-150)*(y-150) < 17*17

    @Test fun edgeAwareRefinementFollowsRoundObjectNotBoundingBox() {
        frame({ x,y -> if (circle(x,y)) .085f else 0f },
            { x,y -> if (circle(x,y)) 0xdb4173 else 0x294c5b })
        val result = find()
        assertEquals(1, result.size)
        val item = result.single()
        assertEquals(-1, item.label)
        assertTrue(item.confidence in .4f..1f)
        val inside = item.pixels.count { circle(it%256,it/256) }
        val intersectionOverUnion = inside.toFloat() / (rgb.indices.count { circle(it%256,it/256) } + item.pixels.size - inside)
        assertTrue("IoU=$intersectionOverUnion", intersectionOverUnion > .91f)
        assertTrue((150*256+100) in item.pixels)
        assertTrue((135*256+85) !in item.pixels)
    }

    @Test fun separatesMouseAndBoxAcrossNoisyDepthAndInvalidSamples() {
        fun label(x: Int,y: Int): Int = when {
            (x-95).toDouble().pow(2)/144 + (y-165).toDouble().pow(2)/64 < 1 -> 1
            x in 128..156 && y in 137..157 -> 2
            else -> 0
        }
        frame({ x,y ->
            val bump = when (label(x,y)) { 1 -> .031f; 2 -> .12f; else -> 0f }
            bump + ((x + 3*y)%11 - 5) * .0008f
        }, { x,y -> when (label(x,y)) { 1 -> 0xfefefe; 2 -> 0x139451; else -> 0x734532 } })
        for (i in depth.indices step 13) depth[i] = 0f
        depth[1] = Float.NaN
        depth[10] = Float.POSITIVE_INFINITY
        val items = find()
        assertEquals(2, items.size)
        assertTrue(items.any { it.pixels.count { p -> label(p%256,p/256) == 1 } > 110 })
        assertTrue(items.any { it.pixels.count { p -> label(p%256,p/256) == 2 } > 280 })
        assertTrue(items[0].pixels.toSet().intersect(items[1].pixels.toSet()).isEmpty())
        assertTrue(items.all { it.pixels.all { p -> p in rgb.indices } })
    }

    @Test fun stillDetectsPronouncedSameColorGeometryAndRejectsPaintAlone() {
        frame({x,y -> if (circle(x,y)) .105f else 0f}, {_,_ -> 0x888888})
        assertEquals(1,find().size)
        frame({_,_ -> 0f}, {x,y -> if (circle(x,y)) 0xff7534 else 0x888888})
        assertTrue(find().isEmpty())
    }

    @Test fun ignoresWallIsolatedBadDepthAndMalformedFrames() {
        rgb.fill(0x888888)
        depth.fill(1f)
        assertTrue(DepthMasks.find(rgb,depth,fx,fy,cx,cy,UP).isEmpty())
        frame({_,_ -> 0f}, {_,_ -> 0xffffff})
        depth[2000] *= .7f
        assertTrue(find().isEmpty())
        depth.fill(0f)
        assertTrue(find().isEmpty())
        assertTrue(DepthMasks.find(rgb,FloatArray(1),fx,fy,cx,cy,up).isEmpty())
        assertTrue(DepthMasks.find(rgb,depth,Float.NaN,fy,cx,cy,up).isEmpty())
    }
}
