package com.passworked.pulsepop

import org.junit.Assert.*
import org.junit.Test

class FollowTest {
    private val blue = V(.1f,.3f,.9f)
    private val red = V(.9f,.2f,.1f)
    private fun piece(x: Float, tint: V, id: Int = 41) = Candidate(
        V(x,1f,-1.5f),V(.055f,.10f,.066f),Cutout(id,tint,listOf(V(x,1f,-1.49f)))
    )
    @Test fun movesKeepTrackAndHealthIncludingAfterCrossing() {
        val g = Game()
        g.observe(listOf(piece(-.13f,blue),piece(.13f,red)),200)
        val followed = g.targets[0]!!
        assertTrue(followed.visible)
        g.fire(followed,210)
        g.observe(listOf(piece(.06f,red),piece(-.06f,blue)),320)
        g.observe(listOf(piece(-.035f,red),piece(.035f,blue)),440)
        g.observe(listOf(piece(.145f,blue),piece(-.145f,red)),560)
        assertEquals(2, followed.hp)
        assertEquals(3, g.targets[1]!!.hp)
        assertEquals(.145f, followed.box.center.x, .015f)
        assertEquals(blue, followed.box.cutout?.tint)
        assertEquals(.145f, followed.box.cutout!!.vertices.first().x, .0001f)
        assertEquals(2,g.targets.count {it!=null})
    }
    @Test fun shortOcclusionKeepsDamageAndLongLossRemovesGhost() {
        val g = Game()
        g.observe(listOf(piece(.1f,blue)),10)
        g.fire(g.targets[0],45)
        g.observe(emptyList(),130)
        g.observe(listOf(piece(.18f,blue)),360)
        assertEquals(2,g.targets[0]?.hp)
        g.tick(1600)
        assertTrue(g.targets.all { it == null })
    }
    @Test fun cameraUpgradesMeshButMeshNeverOverwritesSilhouette() {
        val g = Game()
        val a = piece(.1f,blue)
        g.observe(listOf(a.copy(cutout=null)),0)
        g.observe(listOf(a),150)
        g.observe(listOf(a.copy(cutout=null)),440)
        assertEquals(1,g.targets.count {it!=null})
        assertSame(a.cutout,g.targets[0]?.box?.cutout)
    }
}
