package com.passworked.pulsepop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EdgeMeshTest {
    private fun mask(inside: (Int, Int) -> Boolean) =
        BooleanArray(256 * 256) { inside(it % 256, it / 256) }

    private fun point(x: Int, y: Int): V {
        require(x in 0..256 && y in 0..256)
        return V(x / 256f, -y / 256f, -1f)
    }

    private fun mesh(bits: BooleanArray, width: Float = .004f): List<Face> {
        val points = silhouetteEdges(bits, width, ::point)
        assertEquals(0, points.size % 6)
        assertTrue(points.size <= 9216 && points.all { it.finite() })
        return points.chunked(3) { Face(it[0], it[1], it[2]) }
    }

    private fun List<Face>.covers(x: Float, y: Float): Boolean {
        val p = V(x / 256f, -y / 256f, -1f)
        return any { f ->
            (f.b - f.a).cross(p - f.a).z >= 0f &&
                (f.c - f.b).cross(p - f.b).z >= 0f &&
                (f.a - f.c).cross(p - f.c).z >= 0f
        }
    }

    @Test fun filledFrameHasFourOuterSidesAndNoInteriorStrokes() {
        val faces = mesh(BooleanArray(65536) { true })
        assertTrue(faces.size in 8..512)
        assertTrue(faces.covers(.5f, 125f))
        assertTrue(faces.covers(255.5f, 125f))
        assertTrue(faces.covers(41f, .5f))
        assertTrue(faces.covers(20f, 255.5f))
        assertTrue(faces.all { f -> listOf(f.a, f.b, f.c).all { v ->
            v.x <= .00401f || v.x >= .99599f || v.y >= -.00401f || v.y <= -.99599f
        } })
        assertTrue(!faces.covers(128f, 128f))
    }

    @Test fun innerHolesAndOpenGapsRemainEmptyAcrossTheWholeMask() {
        fun inside(x: Int, y: Int) = x in 32..223 && y in 22..233 &&
            !(x in 53..76 && y in 44..157) && !(x in 158..189 && y > 61)
        val bits = mask(::inside)
        val faces = mesh(bits)
        assertTrue(faces.isNotEmpty())
        // At 1/256 m per pixel the default stroke covers only the first foreground pixel.
        for (y in 0..255 step 3) for (x in 0..255) {
            val rim = inside(x,y) && !(inside(x-1,y) && inside(x+1,y) && inside(x,y-1) && inside(x,y+1))
            assertEquals("($x,$y)", rim, faces.covers(x+.5f, y+.5f))
        }
    }

    @Test fun widthIsInMetersAndCannotOverflowThinOrDiagonalFeatures() {
        val shape = mask { x, y -> (x in 10..14 && y in 10..14) || (x == 15 && y >= 15) }
        val thin = mesh(shape, .5f / 256f)
        assertTrue(thin.covers(10.25f, 12.5f))
        assertTrue(!thin.covers(10.75f, 12.5f))
        val thick = mesh(shape, 2f / 256f)
        assertTrue(thick.covers(11.75f, 12.5f))
        assertTrue(!thick.covers(12.5f, 12.5f))
        assertTrue(thick.covers(15.5f, 81.5f))
        assertTrue(!thick.covers(16.5f, 81.5f))
        assertTrue(!thick.covers(14.5f, 15.5f))
        assertTrue(!thick.covers(15.5f, 14.5f))
    }

    @Test fun overBudgetNoiseNeverJoinsDisjointParts() {
        val bits = mask { x, y -> (x + y) % 2 == 0 }
        val faces = mesh(bits)
        assertEquals(3072, faces.size)
        for (f in faces) {
            val mid = (f.a + f.b + f.c) / 3f
            assertTrue(bits[(-mid.y * 256).toInt() * 256 + (mid.x * 256).toInt()])
        }
    }

    @Test fun invalidInputsProduceNoTriangles() {
        assertTrue(mesh(BooleanArray(65536)).isEmpty())
        assertTrue(mesh(BooleanArray(255)).isEmpty())
        assertTrue(mesh(BooleanArray(65536) { true }, Float.NaN).isEmpty())
        assertTrue(mesh(BooleanArray(65536) { true }, 0f).isEmpty())
    }
}
