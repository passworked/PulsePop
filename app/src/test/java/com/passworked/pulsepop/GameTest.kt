package com.passworked.pulsepop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GameTest {
    private val game = Game()
    private val origin = V(0f, 1.5f, 0f)
    private val hand = Ray(origin, V(0f, 0f, -1f))
    private fun point(x: Float, depth: Float = 1.5f) = V(x, origin.y, -depth)
    private fun box(x: Float) = Candidate(point(x), V(.08f, .1f, .08f))
    private fun toward(p: V, from: V = origin) = Ray(from, (p - from).unit())
    private fun mark(x: Float, depth: Float = 1.5f): Target {
        val p = point(x, depth)
        assertTrue(game.mark(p, 0L))
        return game.targets.filterNotNull().single { it.box.center == p }
    }

    @Test fun analogTriggerRequiresFullReleasePastLowerThreshold() {
        val trigger = Trigger()
        assertFalse(trigger.update(false, .67f))
        assertTrue(trigger.update(false, .68f))
        for (value in listOf(1f, .65f, .28f, .75f)) assertFalse(trigger.update(false, value))
        assertFalse(trigger.update(false, .27f))
        assertFalse(trigger.update(false, .45f))
        assertTrue(trigger.update(false, .8f))
    }

    @Test fun digitalAndAnalogEventsShareOneLatchPerHand() {
        val left = Trigger()
        val right = Trigger()
        assertTrue(left.update(true, 0f))
        assertFalse(left.update(true, 1f))
        assertTrue(right.update(false, 1f))
        assertFalse(left.update(false, .4f))
        assertFalse(left.update(true, 1f))
        assertFalse(left.update(false, 0f))
        assertTrue(left.update(true, 0f))
        assertFalse(right.update(true, 1f))
    }

    @Test fun nearestDirectHitBeatsEyeChoiceAndExistingLockInAnySlot() {
        val side = mark(.13f)
        mark(0f, 2f)
        val front = mark(0f, 1f)
        val lock = game.aim(hand, toward(side.box.center), side)!!
        assertSame(front, lock.target)
        assertFalse(lock.assisted)
        assertSame(front, game.aim(hand, null)!!.target)
    }

    @Test fun gazeHelpsOnlyWhenBothHandAndEyesAreCloseEnough() {
        val target = mark(.13f)
        val eye = V(-.2f, 1.65f, .22f)
        val gaze = toward(target.box.center, eye)
        assertNull(game.aim(hand, null))
        val lock = game.aim(hand, gaze)!!
        assertTrue(lock.assisted)
        assertSame(target, lock.target)
        assertNull(game.aim(hand, toward(point(-.25f), eye), target))
        assertNull(game.aim(toward(point(-.18f)), gaze, target))
        assertNull(game.aim(hand, null, target))
    }

    @Test fun gazeResolvesTwoNearMissesAndPriorLockOnlyBreaksCloseTies() {
        val left = mark(-.075f)
        val right = mark(.075f)
        assertNull(game.aim(hand, null))
        assertSame(right, game.aim(hand, hand, right)!!.target)
        assertSame(left, game.aim(hand, hand, left)!!.target)
        assertSame(right, game.aim(hand, toward(right.box.center), left)!!.target)
        assertSame(left, game.aim(hand, toward(left.box.center), right)!!.target)
    }

    @Test fun lookingAtAnObjectsEdgeCountsEvenWhenItsCenterIsOutsideTheGazeCone() {
        val item = Candidate(point(.16f), V(.22f, .1f, .08f))
        game.observe(listOf(item), 0L)
        game.observe(listOf(item), 400L)
        val gaze = toward(point(.06f))
        assertNull(hand.hit(item))
        assertTrue(gaze.dir.dot(toward(item.center).dir) < .998135f)
        assertTrue(game.aim(hand, gaze)!!.assisted)
        assertNull(game.aim(hand, toward(point(.02f))))
    }

    @Test fun singleScanDoesNotExposeATargetAndConfirmedTargetsSurviveShortDropouts() {
        val scan = listOf(box(0f))
        game.observe(scan, 0L)
        val pending = game.targets.filterNotNull().single()
        assertFalse(pending.visible)
        assertNull(game.aim(hand, hand))
        assertFalse(game.fire(pending, 10L))
        assertEquals(LIFE, pending.hp)
        game.tick(901L)
        assertNull(game.targets[pending.slot])

        game.observe(scan, 1000L)
        game.observe(scan, 1400L)
        val target = game.aim(hand, null)!!.target
        assertNotSame(pending, target)
        game.fire(target, 1450L)
        game.observe(emptyList(), 1800L)
        game.tick(3100L)
        assertSame(target, game.aim(hand, null)!!.target)
        assertEquals(LIFE - 1, target.hp)
        game.tick(3300L)
        assertNull(game.aim(hand, null))
    }

    @Test fun jitterAndReorderedDetectionsPreserveEachTargetsDamage() {
        val scan = listOf(box(-.05f), box(.05f))
        game.observe(scan, 0L)
        game.observe(scan.reversed(), 400L)
        val left = game.targets.filterNotNull().single { it.box.center.x < 0f }
        val right = game.targets.filterNotNull().single { it.box.center.x > 0f }
        game.fire(left, 500L)
        // Both old targets could match the central detection. The nearer pair wins first.
        game.observe(listOf(box(.045f), box(0f)), 800L)
        assertEquals(2, game.targets.count { it != null })
        assertSame(left, game.targets[left.slot])
        assertSame(right, game.targets[right.slot])
        assertTrue(left.box.center.x > -.05f && left.box.center.x < 0f)
        assertTrue(right.box.center.x > .045f && right.box.center.x < .05f)
        assertEquals(LIFE - 1, left.hp)
        assertEquals(LIFE, right.hp)
    }

    @Test fun destroyedAutoTargetCannotReappearViaRescanOrMarkDuringCooldown() {
        val scan = listOf(box(0f))
        game.observe(scan, 0L)
        game.observe(scan, 400L)
        val old = game.aim(hand, null)!!.target
        assertFalse(game.fire(old, 500L))
        assertFalse(game.fire(old, 600L))
        assertTrue(game.fire(old, 700L))
        assertFalse(old.visible)
        assertNull(game.aim(hand, hand))
        assertFalse(game.fire(old, 800L))
        assertEquals(1, game.score)
        game.observe(emptyList(), 3000L)
        assertNull(game.targets[old.slot])
        game.observe(listOf(box(.01f)), 6199L)
        assertTrue(game.targets.all { it == null })
        assertFalse(game.mark(point(.02f), 6199L))
        game.observe(scan, 6200L)
        game.observe(scan, 6600L)
        val fresh = game.aim(hand, null)!!.target
        assertNotSame(old, fresh)
        assertFalse(game.fire(old, 6700L))
        assertEquals(LIFE, fresh.hp)
        assertEquals(1, game.score)
    }

    @Test fun repeatedObservationsCannotRestoreHealthBeforeCooldownEnds() {
        val scan = listOf(box(0f))
        game.observe(scan, 0L)
        game.observe(scan, 400L)
        val target = game.aim(hand, null)!!.target
        repeat(LIFE) { game.fire(target, 500L + it * 100L) }
        for (now in 900L until 6200L step 400L) {
            game.observe(scan, now)
            assertNull(game.aim(hand, hand))
            assertEquals(0, target.hp)
        }
        game.tick(6200L)
        assertSame(target, game.aim(hand, null)!!.target)
        assertEquals(LIFE, target.hp)
        assertEquals(1, game.score)
    }

    @Test fun manualMarkIsPersistentUniqueAndBoundedBySlotCount() {
        val first = mark(0f)
        assertEquals(Kind.MARK, first.kind)
        assertTrue(first.visible)
        assertFalse(game.mark(point(.01f), 0L))
        game.observe(listOf(box(.01f)), 5000L)
        assertSame(first, game.targets.filterNotNull().single())
        for (i in 1 until SLOTS) assertTrue(game.mark(point(.2f * i), 5100L))
        assertFalse(game.mark(point(-.2f), 5200L))
        game.clear()
        val replacement = mark(.3f)
        assertEquals(first.slot, replacement.slot)
        assertFalse(game.fire(first, 5300L))
        assertEquals(LIFE, first.hp)
        assertEquals(LIFE, replacement.hp)
    }

    @Test fun practiceClearsRoomTargetsAndRespawnsOnlyAfterCooldown() {
        val old = mark(.2f)
        repeat(LIFE) { game.fire(old, it * 100L) }
        assertEquals(1, game.score)
        game.practice(hand, 1000L)
        assertEquals(0, game.score)
        assertEquals(0, game.streak)
        val items = game.targets.filterNotNull()
        assertEquals(3, items.size)
        assertTrue(items.all { it.visible && it.kind == Kind.PRACTICE })
        assertTrue(items.any { it.box.center.x < 0f } && items.any { it.box.center.x > 0f })
        val middle = game.aim(hand, null)!!.target
        assertEquals(hand.at(1.4f), middle.box.center)
        for (i in 1..LIFE) game.fire(middle, 1000L + i * 100L)
        assertEquals(1, game.score)
        assertEquals(2, items.count { it.visible })
        game.tick(6799L)
        assertNull(game.aim(hand, null))
        game.tick(6800L)
        assertSame(middle, game.aim(hand, null)!!.target)
        assertEquals(LIFE, middle.hp)
    }

    @Test fun missesAndTimeoutsBreakStreakWithoutChangingScoreOrHealth() {
        val target = mark(0f)
        game.fire(target, 100L)
        game.fire(target, 200L)
        assertEquals(2, game.streak)
        assertFalse(game.fire(null, 300L))
        assertEquals(0, game.streak)
        assertEquals(1, target.hp)
        assertTrue(game.fire(target, 400L))
        assertEquals(1, game.streak)
        game.tick(2700L)
        assertEquals(0, game.streak)
        assertEquals(1, game.score)
    }

    @Test fun markingUsesNearestTriangleRegardlessOfWindingOrInputOrder() {
        fun face(d: Float) = Face(point(-.2f, d), point(.2f, d), point(0f, d) + UP * .3f)
        val near = face(1f)
        val reversed = Face(near.a, near.c, near.b)
        val far = face(2f)
        val outside = Face(point(.3f), point(.5f), point(.4f) + UP)
        val degenerate = Face(origin, origin, origin)
        val rejected = listOf(outside, degenerate, face(-1f), face(.01f), face(5f))
        assertNull(hand.nearest(rejected))
        assertNull(hand.nearest(listOf(far), limit = 1.9f))
        assertEquals(1f, hand.nearest(rejected + far + reversed)!!, .0001f)
        val at = hand.at(hand.nearest(listOf(near, far))!!)
        assertTrue(game.mark(at, 0L))
        assertEquals(1f, (game.aim(hand, null)!!.target.box.center - origin).length(), .0001f)
    }

    @Test fun parallelRayHonorsBoxToleranceAndFiniteReach() {
        assertEquals(1.46f, hand.hit(box(0f), 0f)!!, .0001f)
        assertNull(hand.hit(box(.05f), 0f))
        assertTrue(hand.hit(box(.05f)) != null)
        assertNull(hand.hit(box(.06f)))
        assertNull(hand.hit(box(0f).copy(center = point(0f, -1f))))
        assertNull(hand.hit(box(0f).copy(center = point(0f, 5f))))
    }
}
