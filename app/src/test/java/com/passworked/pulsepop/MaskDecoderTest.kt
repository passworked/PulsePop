package com.passworked.pulsepop

import org.junit.Assert.*
import org.junit.Test

class MaskDecoderTest {
    private val model = MaskDecoder()
    private fun add(id: Int, label: Int = 41, score: Float = .85f) {
        fun set(k: Int, v: Float) { model.head[k*2100+id] = v }
        set(0,.5f); set(1,.3125f); set(2,.125f); set(3,.1875f)
        set(label + 4, score)
        set(84, 1f)
        for (i in 0 until 80*80) model.proto[i*32] = if (i/80 < 25) 1f else -1f
    }

    @Test fun rectifiedLetterboxingIsInvertedForMaskAndBox() {
        add(0)
        val mask = model.decode(240).single()
        assertEquals(41,mask.label)
        assertEquals(112,mask.pixels.first()%256)
        assertEquals(32,mask.pixels.first()/256)
        assertEquals(63,mask.pixels.last()/256)
        assertEquals(32*32,mask.pixels.size)
        assertEquals(56,model.decode(320).single().pixels.first()/256)
    }

    @Test fun competingLabelsAndDuplicateDetectionsDoNotMakeMoreTargets() {
        add(0)
        add(1,67,.57f)
        assertEquals(41, model.decode().single().label)
        model.head[4*2100] = .97f
        model.head[4*2100+1] = .88f
        assertTrue(model.decode().isEmpty())
    }

    @Test fun zoomDeduplicatesPixelsAndRejectsClippedSilhouettes() {
        add(0)
        val mask = model.decode(240).single()
        val zoom = mask.fromCrop(128)!!
        assertEquals(16*16,zoom.pixels.size)
        assertEquals(120,zoom.pixels.first()%256)
        assertEquals(80,zoom.pixels.first()/256)
        mask.pixels[0] = 0
        assertNull(mask.fromCrop(128))
    }
}
