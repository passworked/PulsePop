package com.passworked.pulsepop

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReliefTest {
    private val eye = V(0f, 1.45f, 0f)
    private val view = V(0f, -.5f, -1f)

    // Single connected mesh with no independent object triangles.
    private fun surface(step: Float, y: (Float, Float) -> Float): List<Face> {
        fun point(i: Int, j: Int): V {
            val x = i * step
            val z = j * step
            return V(x, .76f + y(x, z), -1.3f + z)
        }
        val faces = ArrayList<Face>()
        for (i in -12 until 12) for (j in -9 until 9) {
            val a = point(i,j)
            val b = point(i+1,j)
            val c = point(i+1,j+1)
            val d = point(i,j+1)
            faces.add(Face(a,b,c))
            faces.add(Face(a,c,d))
        }
        return faces
    }

    @Test fun separatesJoinedPeaksEvenOnSlopingDesk() {
        val fused = surface(.035f) { x, z ->
            val bridge = if (abs(x) < .15f && abs(z) < .05f) .054f else 0f
            val left = .14f - max(abs(x+.105f), abs(z)) * 1.2f
            val right = .115f - max(abs(x-.105f), abs(z)) * .95f
            .055f * x + max(bridge, max(left,right))
        }
        val items = Relief.detect(fused, eye, view).sortedBy { it.center.x }
        assertEquals(items.toString(), 2, items.size)
        assertEquals(-.105f, items[0].center.x, .035f)
        assertEquals(.105f, items[1].center.x, .035f)
        assertTrue(items.all { it.size.y > .07f })
    }

    @Test fun findsSparseRaisedPatchWithHolesAndIrregularSupport() {
        val sparse = surface(.06f) { x, z ->
            .08f*z + if (abs(x) <= .061f && abs(z) <= .061f) .09f else 0f
        }.filterIndexed { index, _ -> index % 7 != 0 }
        val items = Relief.detect(sparse, eye, view)
        assertEquals(items.toString(), 1, items.size)
        assertEquals(.09f, items.single().size.y, .035f)
    }

    @Test fun acceptsRealSidesWhenTableWasNotObserved() {
        val foot = listOf(V(-.05f,.73f,-1.35f), V(.05f,.73f,-1.35f),
            V(.05f,.73f,-1.25f), V(-.05f,.73f,-1.25f))
        val top = foot.map { it + UP * .11f }
        val cap = listOf(Face(top[0],top[1],top[2]),Face(top[0],top[2],top[3]))
        assertTrue(Relief.detect(cap, eye, view).isEmpty())
        val sides = foot.indices.flatMap { i ->
            val j = (i+1)%4
            listOf(Face(foot[i],top[i],top[j]),Face(foot[i],top[j],foot[j]))
        }
        val item = Relief.detect(sides + cap, eye, view).single()
        assertEquals(.11f, item.size.y, .005f)
    }

    @Test fun rejectsVerticalScreensFlatSurfacesRampsAndNoise() {
        val screen = listOf(Face(V(-.3f,.76f,-1.2f),V(.3f,.76f,-1.2f),V(.3f,1.1f,-1.2f)),
            Face(V(-.3f,.76f,-1.2f),V(.3f,1.1f,-1.2f),V(-.3f,1.1f,-1.2f)))
        val tilted = surface(.035f) { x, z -> x * .18f + min(.007f, abs(z) * .1f) }
        assertTrue(Relief.detect(tilted + screen, eye, view).isEmpty())
        val noise = surface(.025f) { x, z -> if (x == 0f && z == 0f) .15f else .01f }
        assertTrue(Relief.detect(noise, eye, view).isEmpty())
        assertTrue(Relief.detect(emptyList(), eye, view).isEmpty())
    }

    @Test fun blocksOccludedAndOutOfViewPeaks() {
        val desk = surface(.04f) { x, z -> if (max(abs(x), abs(z)) < .06f) .12f else 0f }
        val cover = Face(V(-1f,0f,-.6f), V(1f,0f,-.6f), V(0f,3f,-.6f))
        assertEquals(1, Relief.detect(desk, eye, view).size)
        assertTrue(Relief.detect(desk + cover, eye, view).isEmpty())
        assertTrue(Relief.detect(desk, eye, view * -1f).isEmpty())
    }
}
