package com.passworked.pulsepop

import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.AnchorComponent
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.AccessibilityComponent
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Color4
import com.pico.spatial.ui.foundation.content.setAccessibilityActions
import kotlin.math.*
import kotlin.random.Random

private val Z = Vector3(0f,0f,1f)
private val ZERO = V(0f,0f,0f)
private fun Entity.transform() = checkNotNull(components.get(TransformComponent::class.java))
private fun Entity.place(at: V, q: Quat, size: V? = null) {
    val t = transform()
    t.setPosition(at.vec())
    t.setQuaternion(q)
    if (size != null) t.setScaleVector(size.vec())
}
private fun Entity.changeValue(value: String) {
    val node = components.get(AccessibilityComponent::class.java) ?: return
    if (node.value != value) node.value = value
}
private fun uniform(n: Float) = V(n,n,n)
private fun alignZ(dir: V): Quat = if (dir.z < -.9999f)
    Quat(0f,1f,0f,0f) else Quat(-dir.y,dir.x,0f,1f+dir.z).normalize()

/** A single unlit unit mesh. Only the registered target roots own accessibility state. */
internal class Display {
    val root = Entity()
    private val cube = MeshResource.createBox(Vector3(1f,1f,1f))
    private val palette = listOf(
        0x0B172B, 0xC4FF53, 0xFF6C36, 0xFFFFFF, 0x49E6FF, 0x283C56, 0xFFD847
    ).map { rgb -> UnlitMaterial.create().apply {
        setBaseColor(Color4((rgb shr 16)/255f, ((rgb shr 8) and 255)/255f, (rgb and 255)/255f,1f))
    } }
    private fun group(parent: Entity = root) = Entity().also { parent.addChild(it) }
    private fun block(parent: Entity, color: Int, size: V, at: V = ZERO, angle: Float = 0f) =
        ModelEntity(cube,palette[color]).also {
            parent.addChild(it)
            it.place(at,Quat(Z,angle),size)
        }

    private inner class Marker() {
        val anchor = group().apply {
            enabled = false
        }
        private val bar = group(anchor)
        private val back = block(bar,0,V(.102f,.017f,.004f))
        private val bars = List(LIFE) { i ->
            block(bar,1,V(.029f,.0095f,.002f),V((i-1)*.032f,0f,.003f),-.06f)
        }
        private val last = block(bar,2,V(.029f,.0095f,.002f),V(-.032f,0f,.003f),-.06f)
        private val flash = block(bar,3,V(.098f,.013f,.002f),V(0f,0f,.005f))
        private val dummy = group(anchor).apply {
            block(this,0,V(.114f,.114f,.032f),angle=.7854f)
            block(this,5,V(.094f,.094f,.016f),V(0f,0f,.022f),.7854f)
            block(this,2,V(.066f,.066f,.016f),V(0f,0f,.034f),.7854f)
            block(this,6,V(.034f,.034f,.016f),V(0f,0f,.046f),.7854f)
            block(this,3,V(.014f,.014f,.016f),V(0f,0f,.058f),.7854f)
        }
        private var shown: Target? = null
        private var oldHp = -1
        fun update(t: Target?, frame: Frame, now: Long) {
            if (t == null || !t.visible) {
                if (shown != null) {
                    anchor.enabled = false
                    anchor.changeValue(if (t?.hp == 0) "已击破" else "已离开")
                    shown = null
                }
                return
            }
            val center = t.box.center
            val distance = (center-frame.view.ray.origin).length().coerceIn(.75f,2.1f)
            val head = frame.view.rotation
            anchor.place(root.convertPositionFrom(center.vec(),null).v(),root.convertRotationFrom(head,null))
            if (shown !== t || oldHp != t.hp) {
                shown = t
                oldHp = t.hp
                anchor.enabled = true
                dummy.enabled = t.kind == Kind.PRACTICE
                bars.forEachIndexed { i, b -> b.enabled = i < t.hp && t.hp > 1 }
                last.enabled = t.hp == 1
                anchor.changeValue("剩余 ${t.hp} / $LIFE")
            }
            val elapsed = now - t.hurt
            val bump = (1f - elapsed/180f).coerceIn(0f,1f)
            flash.enabled = elapsed < 68
            val size = t.box.size
            val half = if (t.box.cutout?.label == PERSON) size.y*.5f else max(size.y, max(size.x,size.z))*.51f
            bar.place(V(0f,half+.028f*distance,0f),Quat.identity(),uniform(distance*(1f+.22f*bump)))
            if (dummy.selfEnabled) dummy.transform().setScaleVector(uniform(1f-.2f*bump).vec())
        }
    }
    private val slots = List(SLOTS) { Marker() }

    private val reticle = group().apply {
        block(this,0,uniform(.008f),angle=.7854f)
        block(this,3,uniform(.0045f),V(0f,0f,.005f),.7854f)
        for (i in 0..3) {
            val a = i * 1.5707964f
            val at = V(.013f*cos(a),.013f*sin(a),0f)
            block(this,0,V(.010f,.0045f,.002f),at,a)
            block(this,3,V(.008f,.002f,.002f),at+V(0f,0f,.002f),a)
        }
        enabled = false
    }
    private val brackets = group().apply {
        for (x in listOf(-1f,1f)) for (y in listOf(-1f,1f)) {
            block(this,2,V(.19f,.028f,.02f),V(x*.42f,y*.5f,0f))
            block(this,2,V(.028f,.19f,.02f),V(x*.5f,y*.42f,0f))
        }
        enabled = false
    }
    private val assisted = block(reticle,4,uniform(.007f),V(0f,0f,.009f),.7854f)
    private val tracer = block(root,6,uniform(.001f)).apply { enabled = false }
    private var tracerUntil = 0L
    private inner class Shard(val id: Int) {
        val entity = block(root,intArrayOf(1,2,3,6,2)[id%5],uniform(.001f)).apply { enabled = false }
        var start = ZERO
        var velocity = ZERO
        var time = 0L
        var lifetime = 0f
        var radius = 0f
        val axis = Vector3(1f,.2f*id,.4f)
        fun animate(now: Long) {
            if (!entity.selfEnabled) return
            val dt = .001f * (now-time)
            if (dt >= lifetime) { entity.enabled = false; return }
            val point = start + velocity*dt - UP*(1.7f*dt*dt)
            val s = radius*(1f-dt/lifetime)
            entity.place(point,Quat(axis,id+dt*10f),V(s,s*.58f,s*1.8f))
        }
    }
    private val shards = List(40) { Shard(it) }
    private var next = 0
    private var panel: Entity? = null

    fun attach(content: SpatialViewContent, readout: Entity?) {
        content.addEntity(root)
        val target1 = slots[0].anchor
        target1.components.set(AccessibilityComponent(label = "玩家轮廓 1", value = "未发现").apply { isAccessibilityElement = true })
        content.setAccessibilityActions(target1, "target.one") {}
        val target2 = slots[1].anchor
        target2.components.set(AccessibilityComponent(label = "玩家轮廓 2", value = "未发现").apply { isAccessibilityElement = true })
        content.setAccessibilityActions(target2, "target.two") {}
        val target3 = slots[2].anchor
        target3.components.set(AccessibilityComponent(label = "玩家轮廓 3", value = "未发现").apply { isAccessibilityElement = true })
        content.setAccessibilityActions(target3, "target.three") {}
        val target4 = slots[3].anchor
        target4.components.set(AccessibilityComponent(label = "玩家轮廓 4", value = "未发现").apply { isAccessibilityElement = true })
        content.setAccessibilityActions(target4, "target.four") {}
        val target5 = slots[4].anchor
        target5.components.set(AccessibilityComponent(label = "玩家轮廓 5", value = "未发现").apply { isAccessibilityElement = true })
        content.setAccessibilityActions(target5, "target.five") {}
        val target6 = slots[5].anchor
        target6.components.set(AccessibilityComponent(label = "玩家轮廓 6", value = "未发现").apply { isAccessibilityElement = true })
        content.setAccessibilityActions(target6, "target.six") {}
        panel = readout
        if (readout != null) {
            val dock = group()
            dock.components.set(AnchorComponent().apply { positionOffset = Vector3(0f,-.31f,-1.05f) })
            dock.addChild(readout)
        }
    }
    fun status(message: String) { panel?.changeValue(message) }
    fun shot(hand: Ray, t: Target?, burst: Boolean, now: Long) {
        val from = root.convertPositionFrom(hand.at(.04f).vec(),null).v()
        val to = root.convertPositionFrom((t?.box?.center ?: hand.at(2.8f)).vec(),null).v()
        val delta = to - from
        tracer.place((from+to)*.5f,alignZ(delta.unit()),V(.0035f,.0035f,delta.length()))
        tracer.enabled = true
        tracerUntil = now+60
        if (t == null) return
        val size = t.box.size.maxAxis().coerceIn(.09f,.25f)
        repeat(if (burst) 28 else 7) { i ->
            val s = shards[next++%shards.size]
            val a = 2.4f*i
            val y = Random.nextFloat()*1.7f-.6f
            val dir = V(sin(a),y,cos(a)).unit()
            s.start = to + dir*(.3f*size)
            s.velocity = dir*((if (burst) .85f else .33f)*(.5f+Random.nextFloat())) + UP*.27f
            s.radius = size*(if (burst) .16f else .08f)*(.45f+Random.nextFloat())
            s.lifetime = (if (burst) .44f else .16f)+Random.nextFloat()*.18f
            s.time = now
            s.entity.enabled = true
        }
    }

    fun draw(frame: Frame, game: Game, ray: Ray?, lock: Lock?, now: Long) {
        for (i in slots.indices) slots[i].update(game.targets[i],frame,now)
        tracer.enabled = now < tracerUntil
        shards.forEach { it.animate(now) }
        reticle.enabled = ray != null
        brackets.enabled = lock != null && lock.target.visible && lock.target.box.cutout == null
        if (ray == null) return
        val box = lock?.target?.box
        val at = if (box?.cutout != null && !lock.assisted)
            box.cutout.intersect(ray,box)?.let(ray::at) ?: box.center else box?.center ?: ray.at(1.35f)
        val d = (at-frame.view.ray.origin).length().coerceIn(.48f,2.75f)
        val q = root.convertRotationFrom(frame.view.rotation,null)
        val local = root.convertPositionFrom(at.vec(),null).v()
        reticle.place(local,q,uniform(d))
        assisted.enabled = lock?.assisted == true
        if (box != null && brackets.selfEnabled) {
            val span = box.size.maxAxis() + .024f*d
            brackets.place(local,q,uniform(span))
        }
    }
    fun reset() {
        tracerUntil = 0
        tracer.enabled = false
        reticle.enabled = false
        brackets.enabled = false
        shards.forEach { it.entity.enabled = false }
    }
    fun close() {
        root.destroy()
        cube.close()
        palette.forEach { it.close() }
    }
}
