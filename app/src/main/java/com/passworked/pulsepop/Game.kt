package com.passworked.pulsepop

import kotlin.math.*

internal const val SLOTS = 6
internal const val LIFE = 3
internal enum class Kind { AUTO, MARK, PRACTICE }
internal class Target(val slot: Int, var box: Candidate, var kind: Kind, var seen: Long) {
    var velocity = V(0f,0f,0f)
    var hp = LIFE
    var hurt = -10000L
    var confirmed = kind != Kind.AUTO || box.cutout?.let { it.label >= 0 && it.label < 80 } == true
    val visible get() = confirmed && hp > 0
}
internal data class Lock(val target: Target, val assisted: Boolean)
internal class Game {
    val targets = arrayOfNulls<Target>(SLOTS)
    var score = 0
        private set
    var streak = 0
        private set
    private var lastHit = -10000L
    private val spent = mutableListOf<Pair<Candidate,Long>>()

    fun clear() {
        targets.fill(null)
        spent.clear()
        streak = 0
        score = 0
    }
    fun tick(now: Long) {
        if (now - lastHit > 2200) streak = 0
        spent.removeAll { it.second <= now }
        for (t in targets) {
            t ?: continue
            if (t.hp == 0 && now - t.hurt >= 5500) t.hp = LIFE
            if (t.kind == Kind.AUTO && now - t.seen > (if (t.box.cutout != null) 900 else if (t.confirmed) 1800 else 900)) {
                targets[t.slot] = null
            }
        }
    }
    private fun close(a: Candidate, b: Candidate): Boolean {
        if (a.cutout?.label == PERSON && b.cutout?.label == PERSON) {
            val radius = (max(a.size.x,b.size.x)*.53f).coerceIn(.12f,.38f)
            return (a.center-b.center).length() < radius
        }
        val gate = (.46f * max(a.size.maxAxis(), b.size.maxAxis())).coerceIn(.065f, .145f)
        return (a.center - b.center).length() < gate
    }
    private fun add(box: Candidate, kind: Kind, now: Long): Boolean {
        val slot = targets.indexOfFirst { it == null }
        if (slot == -1) return false
        targets[slot] = Target(slot, box, kind, now)
        return true
    }
    /** No room mesh, freehand mark or other COCO class can enter the live round. */
    fun observePeople(boxes: List<Candidate>, now: Long) {
        observe(boxes.filter { it.cutout?.label == PERSON && it.cutout.vertices.size >= 3 }, now)
    }
    fun observe(boxes: List<Candidate>, now: Long) {
        tick(now)
        val used = BooleanArray(SLOTS)
        // One-to-one nearest matches, independent of detection order.
        val matched = BooleanArray(boxes.size)
        val pairs = mutableListOf<Triple<Float, Int, Target>>()
        for ((i,b) in boxes.withIndex()) for (t in targets) {
            if (t == null || t.kind == Kind.PRACTICE) continue
            val src = t.box.cutout
            val dst = b.cutout
            val dt = ((now - t.seen)*.001f).coerceIn(0f,.35f)
            val distance = (t.box.center + t.velocity*dt - b.center).length()
            if (src != null && dst != null) {
                val color = (src.tint-dst.tint).length()
                val sizeDelta = (t.box.size-b.size).length()
                if (src.label >= 0 && dst.label >= 0 && src.label != dst.label) continue
                if (src.label == PERSON && dst.label == PERSON) {
                    if (distance > (.19f+dt*1.9f).coerceAtMost(.82f) || color > .72f) continue
                    if (distance > .33f && color > .42f) continue
                } else {
                    if (color > .52f || distance > (.085f+dt*.7f).coerceAtMost(.27f)) continue
                    if (distance > .12f && (sizeDelta > .09f || color > .28f)) continue
                }
                pairs += Triple(distance + color*.16f + sizeDelta*.5f,i,t)
            } else if (close(t.box,b) && (dst != null || (src == null && t.kind == Kind.AUTO))) {
                pairs += Triple(distance,i,t)
            }
        }
        for ((_,i,t) in pairs.sortedBy { it.first }) {
            if (matched[i] || used[t.slot]) continue
            matched[i] = true
            used[t.slot] = true
            val b = boxes[i]
            val dt = ((now - t.seen)*.001f).coerceAtLeast(.045f)
            val delta = b.center - t.box.center
            t.velocity = t.velocity*.44f + delta*(.56f/dt)
            val weight = if (b.cutout == null) .37f else if (delta.length() < .018f) .52f else .92f
            t.box = Candidate(t.box.center+delta*weight, t.box.size*.38f+b.size*.62f,b.cutout)
            if (b.cutout != null && t.kind == Kind.MARK) t.kind = Kind.AUTO
            t.seen = now
            t.confirmed = true
        }
        for ((i,b) in boxes.withIndex()) {
            if (matched[i] || spent.any { close(it.first,b) } ||
                targets.any { it != null && close(it.box,b) }) continue
            if (b.cutout != null && targets.none { it == null }) {
                val replace = targets.filterNotNull().filter { it.kind == Kind.AUTO && it.box.cutout == null }
                    .minByOrNull { it.seen }
                if (replace != null) targets[replace.slot] = null
            }
            if (!add(b,Kind.AUTO,now)) break
        }
    }
    fun mark(at: V, now: Long): Boolean {
        val b = Candidate(at,V(.105f,.105f,.105f))
        if (spent.any { close(it.first,b) }) return false
        val near = targets.filterNotNull().firstOrNull { close(it.box,b) }
        if (near?.confirmed == true) return false
        if (near != null) targets[near.slot] = null
        return add(b,Kind.MARK,now)
    }
    fun practice(view: Ray, now: Long) {
        clear()
        val right = if (abs(view.dir.y) > .98f) V(1f,0f,0f) else view.dir.cross(UP).unit()
        val up = right.cross(view.dir)
        for (i in -1..1) {
            val c = view.at(1.4f + .2f * abs(i)) + right * (.38f * i) + up * (.13f * i)
            add(Candidate(c, V(.15f,.15f,.15f)), Kind.PRACTICE, now)
        }
    }

    fun aim(hand: Ray, gaze: Ray?, previous: Target? = null): Lock? {
        var direct: Target? = null
        var depth = Float.MAX_VALUE
        var assist: Target? = null
        var best = Float.MAX_VALUE
        for (t in targets) {
            if (t == null || !t.visible) continue
            val cutout = t.box.cutout
            val hit = if (cutout != null) cutout.intersect(hand,t.box) else hand.hit(t.box)
            if (hit != null && hit < depth) {
                direct = t
                depth = hit
            }
            if (gaze == null || direct != null) continue
            val delta = t.box.center - hand.origin
            val eye = t.box.center - gaze.origin
            val h = hand.dir.dot(delta.unit())
            val g = gaze.dir.dot(eye.unit())
            // 8° barrel gate; eyes must be within 3.5° or on the object itself.
            if (h < .990268f || (g < .998135f && gaze.hit(t.box, .005f) == null)) continue
            val cost = (1f - h) + 3f * (1f - g) + .00015f * delta.length() -
                (if (previous === t) .00055f else 0f)
            if (cost < best) { best = cost; assist = t }
        }
        return direct?.let { Lock(it, false) } ?: assist?.let { Lock(it, true) }
    }

    fun fire(t: Target?, now: Long): Boolean {
        if (t == null || !t.visible || targets[t.slot] !== t) { streak = 0; return false }
        streak = if (now - lastHit > 2200) 1 else streak + 1
        lastHit = now
        t.hurt = now
        t.hp--
        if (t.hp > 0) return false
        score++
        if (t.kind == Kind.AUTO) spent += t.box to (now + 5500)
        return true
    }
}

// Edge latch with separate press and release thresholds. A held trigger cannot auto-fire.
internal class Trigger {
    private var down = false
    fun update(pressed: Boolean, value: Float): Boolean {
        val was = down
        down = pressed || value >= (if (down) .28f else .68f)
        return !was && down
    }
}
