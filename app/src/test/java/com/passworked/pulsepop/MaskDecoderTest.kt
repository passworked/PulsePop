package com.passworked.pulsepop

import org.junit.Assert.*
import org.junit.Test

class MaskDecoderTest {
    private val model = MaskDecoder()
    private fun add(id: Int, label: Int = PERSON, score: Float = .85f) {
        fun set(k: Int, v: Float) { model.head[k*2100+id] = v }
        set(0,.5f); set(1,.3125f); set(2,.125f); set(3,.1875f)
        set(label + 4, score)
        set(84, 1f)
        for (i in 0 until 80*80) model.proto[i*32] = if (i/80 < 25) 1f else -1f
    }

    @Test fun rectifiedLetterboxingIsInvertedForMaskAndBox() {
        add(0)
        val mask = model.decode(240).single()
        assertEquals(PERSON,mask.label)
        assertEquals(112,mask.pixels.first()%256)
        assertEquals(32,mask.pixels.first()/256)
        assertEquals(63,mask.pixels.last()/256)
        assertEquals(32*32,mask.pixels.size)
        assertEquals(56,model.decode(320).single().pixels.first()/256)
    }

    @Test fun competingLabelsAndDuplicateDetectionsDoNotMakeMoreTargets() {
        add(0)
        add(1,PERSON,.57f)
        assertEquals(PERSON, model.decode().single().label)
        model.head[45*2100] = .97f
        model.head[71*2100+1] = .88f
        assertTrue(model.decode().isEmpty())
    }

    @Test fun nonPeopleAreNeverSelected() {
        for (label in 1 until 80) add(label,label,.97f)
        assertTrue(model.decode().isEmpty())
    }

    @Test fun nearPersonLargerThanFormerObjectAreaLimitSurvives() {
        add(0)
        model.head[2100] = .5f
        model.head[4200] = .89f
        model.head[6300] = .95f
        for (i in 0 until 80*80) model.proto[i*32] = 1f
        assertTrue(model.decode(240).single().pixels.size > 40000)
    }
}
