package com.passworked.pulsepop

import org.junit.Assert.*
import org.junit.Test

class OpticsTest {
    private val matrix = floatArrayOf(0f,-1f,0f,.02f, 1f,0f,0f,-.03f, 0f,0f,1f,-.04f, 0f,0f,0f,1f)

    @Test fun physicalPointIncludesTranslationAndGravityOnlyRotates() {
        val optical = Optics(matrix)
        assertTrue((optical.toHead(V(.1f,.2f,-1f))-V(-.18f,.07f,-1.04f)).length() < 1e-5f)
        assertEquals(V(1f,0f,0f),optical.directionFromHead(UP))
    }
    @Test fun rejectsUninitializedReflectionScaleAndNonfinitePoses() {
        for (bad in listOf(FloatArray(16), matrix.copyOf(6), matrix.clone().apply { this[10] = -1f },
            matrix.clone().apply { this[4] = 1.5f }, matrix.clone().apply { this[11] = Float.NaN })) {
            assertThrows(IllegalArgumentException::class.java) { Optics(bad) }
        }
    }
    @Test fun directHitRequiresSolidSilhouetteAndTheCameraCanTakeOverAMark() {
        val k = Lens(160f,160f,128f,128f)
        val shape = (110..146).flatMap { y -> (110..146).filter { x ->
            x !in 123..133 || y !in 123..133
        }.map { x -> 256*y+x } }.toIntArray()
        val obj = Cutout.build(Mask(shape,41,.9f),IntArray(65536),FloatArray(4096){1f},k){it}!!
        val game = Game()
        game.mark(obj.center,0)
        game.observe(listOf(obj),120)
        val start = V(0f,0f,0f)
        assertNull(game.aim(Ray(start,V(0f,0f,-1f)),null))
        val lock = game.aim(Ray(start,k.unproject(117f,128f,1f).unit()),null)!!
        assertEquals(Kind.AUTO,lock.target.kind)
        game.tick(1600)
        assertTrue(game.targets.all { it == null })
    }
}
