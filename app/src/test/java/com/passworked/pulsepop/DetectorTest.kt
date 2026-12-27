package com.passworked.pulsepop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DetectorTest {
    private val eye = V(0f, 1.5f, 0f)
    private val forward = V(0f, -.4f, -1f)
    private fun quad(a: V, b: V, c: V, d: V) = listOf(Face(a,b,c), Face(a,c,d))
    private fun shelf(y: Float = .8f, x: Float = 0f) = quad(
        V(x - 1f,y,-.6f), V(x + 1f,y,-.6f), V(x + 1f,y,-2.6f), V(x - 1f,y,-2.6f)
    )
    private fun box(x: Float, z: Float = -1.5f, y: Float = .8f, w: Float = .08f,
                    h: Float = .13f, depth: Float = w): List<Face> {
        val a = V(x - w/2, y, z - depth/2)
        val b = V(x + w/2, y, z - depth/2)
        val c = V(x + w/2, y, z + depth/2)
        val d = V(x - w/2, y, z + depth/2)
        val t = V(0f, h, 0f)
        return quad(a,b,b+t,a+t) + quad(b,c,c+t,b+t) + quad(c,d,d+t,c+t) +
            quad(d,a,a+t,d+t) + quad(a+t,b+t,c+t,d+t)
    }

    @Test fun separatesNearbyItemsOnSharedPlane() {
        val mesh = shelf() + box(-.07f) + box(.07f, h = .18f)
        val items = Detector.detect(mesh.reversed(), eye, forward).sortedBy { it.center.x }
        assertEquals(2, items.size)
        assertEquals(-.07f, items[0].center.x, .001f)
        assertEquals(.865f, items[0].center.y, .001f)
        assertEquals(.18f, items[1].size.y, .001f)
        assertEquals(.08f, items[1].size.z, .001f)
    }

    @Test fun findsObjectWithOnlyTopAndFrontAndSmallTableHeightError() {
        val mesh = shelf(.81f) + box(.12f, w = .055f, h = .07f).let { it.slice(4..5) + it.takeLast(2) }
        val item = Detector.detect(mesh, eye, forward).single()
        assertEquals(.06f, item.size.y, .001f)
        assertEquals(.12f, item.center.x, .001f)
    }

    @Test fun separatesFloorFromTableAndIgnoresInvalidTriangles() {
        val bad = Face(V(Float.NaN, 0f, 0f), eye, forward)
        val mesh = shelf(0f) + shelf(x = 1.15f) + box(.42f) + box(-.5f, y = 0f) + bad
        val items = Detector.detect(mesh, eye, forward)
        assertEquals(2, items.size)
        assertTrue(items.any { it.center.y < .1f })
        assertTrue(items.any { it.center.y > .8f })
    }

    @Test fun rejectsFurnitureWallNoiseAndSuspendedShapes() {
        val wall = quad(V(-2f,0f,-2.4f), V(2f,0f,-2.4f), V(2f,3f,-2.4f), V(-2f,3f,-2.4f))
        val mesh = shelf() + wall + box(0f,w = .6f,h = .21f) + box(-.71f,h = .8f) +
            box(.5f,h = .035f) + box(.81f,y = 1.01f)
        assertTrue(Detector.detect(mesh, eye, forward).isEmpty())
    }

    @Test fun requiresLocalSupportNotJustAnUnrelatedTableAtSameHeight() {
        assertTrue(Detector.detect(shelf(x = 1.7f) + box(0f), eye, forward).isEmpty())
        assertTrue(Detector.detect(box(0f), eye, forward).isEmpty())
    }

    @Test fun topAndUndersideOfDeskDoNotMakeDuplicateTargets() {
        val mesh = shelf() + shelf(.74f) + box(0f, h = .15f)
        val item = Detector.detect(mesh, eye, forward).single()
        assertEquals(.15f, item.size.y, .001f)
    }

    @Test fun rejectsFlatWallFragmentEvenOnDiagonal() {
        val panel = (0..6).flatMap { i ->
            val a = V(i * .01f, .8f, -1.5f + i * .01f)
            val b = a + V(.01f, 0f, .01f)
            val up = V(0f, .1f, 0f)
            quad(a, b, b + up, a + up)
        }
        assertTrue(Detector.detect(shelf() + panel, eye, forward).isEmpty())
    }

    @Test fun rejectsTargetBehindOccluderOrOutsideView() {
        val panel = quad(V(-1f,0f,-.7f), V(1f,0f,-.7f), V(1f,2f,-.7f), V(-1f,2f,-.7f))
        val mesh = shelf() + box(0f)
        assertTrue(Detector.detect(mesh + panel, eye, forward).isEmpty())
        assertTrue(Detector.detect(mesh, eye, V(0f,0f,1f)).isEmpty())
        assertTrue(Detector.detect(mesh, eye, V(0f,0f,0f)).isEmpty())
        assertTrue(Detector.detect(mesh, V(0f,1.5f,2f), forward).isEmpty())
    }
}
