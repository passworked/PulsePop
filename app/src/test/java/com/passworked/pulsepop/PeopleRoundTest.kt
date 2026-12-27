package com.passworked.pulsepop

import org.junit.Assert.*
import org.junit.Test

class PeopleRoundTest {
    private val lens = Lens(163f,217f,127.75f,127.75f)
    private val pixels = (8..249).flatMap { y ->
        (68..186).filter { x -> !(y in 78..130 && x in 90..105) }.map { x -> y*256+x }
    }.toIntArray()
    private val rgb = IntArray(65536) { 0x4588ca }
    private fun person(x: Float=0f, z: Float=1.72f) = Cutout.build(
        Mask(pixels,PERSON,.95f),rgb,FloatArray(4096){z},lens
    ) { it+V(x,0f,0f) }!!
    private fun ray(x: Int, y: Int) =
        Ray(V(0f,0f,0f),lens.unproject(x.toFloat(),y.toFloat(),1f).unit())

    @Test fun fullHeightMasksAndHolesSurviveTrackingDrawingAndShooting() {
        assertTrue(pixels.size > 18000)
        val real = Mask(pixels,PERSON,.95f)
        assertEquals(real,MaskFlow().update(rgb,FloatArray(4096){1.72f},listOf(real)).single())
        val obj = person()
        assertTrue(obj.size.y > 1.7f)
        assertTrue(obj.cutout!!.edges.size in 6..9216)
        val game = Game()
        game.observePeople(listOf(obj),50)
        val target = game.aim(ray(120,110),null)!!.target
        assertNull(game.aim(ray(95,110),null))
        assertFalse(game.fire(target,75))
        game.observePeople(listOf(person(.31f)),300)
        assertSame(target,game.targets[0])
        assertEquals(2,target.hp)
        assertFalse(game.fire(target,420))
        assertTrue(game.fire(target,700))
        assertEquals(1,game.score)
        assertFalse(target.visible)
        assertTrue(target.box.cutout!!.vertices.isNotEmpty())
    }

    @Test fun tabletopAndMeshFallbackCannotCreateTargetsInLiveMode() {
        val game = Game()
        val a = person()
        val fake = a.copy(cutout = Cutout(41,V(.1f,.2f,.3f),a.cutout!!.vertices))
        repeat(4) { game.observePeople(listOf(fake,a.copy(cutout=null)),it*150L) }
        assertTrue(game.targets.all { it == null })
        game.observePeople(listOf(a),800)
        assertEquals(1,game.targets.count { it?.visible==true })
    }

    @Test fun stereoDropoutKeepsMeasuredSilhouetteWithoutInventingPeople() {
        val fallback = person(z=0f)
        assertTrue(fallback.cutout!!.estimated)
        assertEquals(-2f,fallback.center.z,1e-5f)
        val game = Game()
        game.observePeople(listOf(fallback),100)
        assertNotNull(game.aim(ray(122,155),null))
        game.observePeople(emptyList(),1250)
        assertTrue(game.targets.all { it == null })
    }

    @Test fun twoPeopleCanHaveIndependentDamage() {
        val game = Game()
        game.observePeople(listOf(person(-.8f),person(.8f)),10)
        game.fire(game.targets[0],80)
        game.observePeople(listOf(person(.75f),person(-.73f)),240)
        assertEquals(2,game.targets[0]!!.hp)
        assertEquals(3,game.targets[1]!!.hp)
    }
}
