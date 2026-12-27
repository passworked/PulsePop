package com.passworked.pulsepop

import org.junit.Assert.*
import org.junit.Test

class PersonCheckTest {
    @Test fun rejectsIsolatedLandmarksButAcceptsFrontalOrBackViews() {
        val c = FloatArray(17)
        c[5] = .87f
        c[6] = .64f
        assertFalse(poseEvidence(c))
        c[11] = .59f
        c[12] = .51f
        assertTrue(poseEvidence(c))
        c.fill(.01f)
        c[0] = .89f; c[1] = .86f; c[5] = .62f
        assertTrue(poseEvidence(c))
        c[6] = Float.NaN
        assertFalse(poseEvidence(c))
    }

    @Test fun verifySuccessiveFramesAndForgetAbsentMasks() {
        val gate = PersonHistory()
        val a = Mask(IntArray(500){it+100},PERSON,.70f)
        val b = Mask(IntArray(500){it+200},PERSON,.63f)
        val far = Mask(IntArray(500){it+20500},PERSON,.91f)
        assertTrue(gate.confirm(listOf(a)).isEmpty())
        assertEquals(listOf(b),gate.confirm(listOf(b,far)))
        assertEquals(listOf(far,b),gate.confirm(listOf(far,b)))
        assertTrue(gate.confirm(emptyList()).isEmpty())
        assertTrue(gate.confirm(listOf(far)).isEmpty())
    }
}
