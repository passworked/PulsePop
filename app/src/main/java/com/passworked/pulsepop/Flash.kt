package com.passworked.pulsepop

import android.util.Log
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.resource.Material
import com.pico.spatial.core.ecs.resource.MaterialCullingMode
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.PrimitiveType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.ecs.resource.UnlitMaterial
import com.pico.spatial.core.math.Color4
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Main thread only. Outlines and impacts have independent lifetimes, including on a final hit. */
internal class Flash(private val root: Entity) {
    private companion object {
        const val LIMIT = 9216
        const val STRIDE = 16
        const val DURATION_MS = 200L
        val LIME = Color4(.77f, 1f, .18f, 1f)
        val CYAN = Color4(.04f, 1f, 1f, 1f)
        val WHITE = Color4(1f, 1f, 1f, 1f)
    }

    private class Geometry(val mesh: MeshResource, val entity: ModelEntity, val capacity: Int) {
        fun close() {
            entity.destroy()
            mesh.close()
        }
    }

    private inner class Surface(val name: String, val impact: Boolean) {
        private val material = UnlitMaterial.create().apply {
            setBaseColor(if (impact) WHITE else LIME)
            setCullingMode(MaterialCullingMode.NONE)
        }
        private var geometry: Geometry? = null
        private var uploaded: List<V>? = null
        private var pending: List<V>? = null
        private var focused = false
        private var expires = 0L
        private var retryAt = 0L
        private var failures = 0
        private var generation = 0

        // All vertices are offsets in world axes. Transform just the pivot at commit time.
        private fun write(buffer: ByteBuffer, points: List<V>, count: Int): Boolean {
            val bytes = buffer.order(ByteOrder.nativeOrder())
            val pivot = points.first()
            for (i in 0 until count) {
                val point = if (i < points.size) points[i] else pivot
                val offset = i * STRIDE
                bytes.putFloat(offset, point.x - pivot.x)
                bytes.putFloat(offset + 4, point.y - pivot.y)
                bytes.putFloat(offset + 8, point.z - pivot.z)
                bytes.putInt(offset + 12, -1) // normalized opaque white, tinted by the material
            }
            return true
        }

        // Populate the real triangles before binding the mesh. Grow only at capacity boundaries.
        private fun create(points: List<V>): Geometry {
            var count = 384
            while (count < points.size) count = minOf(count * 2, LIMIT)
            val descriptor = RawMeshDescriptorBuilder().use { builder ->
                builder.streamLayout(RawMeshStreamLayout(bufferSlot = 0, stride = STRIDE))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4,
                        isNormalized = true, recordByteOffset = 12))
                    .vertexCount(count).indexCount(count)
                    .indexType(MeshIndexSizeType.UNSIGNED_SHORT).isDynamic(true)
                    .boundingBox(BoundingBox(Vector3.ZERO, Vector3(5f, 5f, 5f)))
                    .addSubMesh(0, count, 0, "mask", PrimitiveType.TRIANGLES)
                    .build()
            }
            val mesh = descriptor.use { desc ->
                RawMesh.create(desc).use { raw ->
                    check(raw.populateVertexBuffer(0) { write(it, points, count) }) { "vertex upload rejected" }
                    check(raw.populateIndicesBuffer { buffer ->
                        buffer.order(ByteOrder.nativeOrder())
                        repeat(count) { i -> buffer.putShort(i * 2, i.toShort()) }
                        true
                    }) { "index upload rejected" }
                    MeshResource.createWithRawMesh(raw, "PulsePop${name}_${++generation}")
                }
            }
            try {
                val entity = ModelEntity(mesh, arrayOf<Material>(material))
                try {
                    root.addChild(entity)
                    return Geometry(mesh, entity, count)
                } catch (failure: Exception) {
                    entity.destroy()
                    throw failure
                }
            } catch (failure: Exception) {
                mesh.close()
                throw failure
            }
        }

        fun request(points: List<V>?, lock: Boolean, now: Long) {
            if (points == null) {
                if (pending != null || uploaded != null) reset()
                return
            }
            if (focused != lock) {
                focused = lock
                material.setBaseColor(if (lock) CYAN else LIME)
            }
            if (points === uploaded) {
                pending = null
                failures = 0
                retryAt = 0L
                if (impact) expires = now + DURATION_MS
                return
            }
            if (points === pending) return
            if (points.size !in 3..LIMIT || points.size % 3 != 0 || points.any { !it.finite() }) {
                reset()
                return
            }
            pending = points
            update(now)
        }

        fun update(now: Long) {
            if (expires != 0L && now >= expires) {
                geometry?.entity?.enabled = false
                uploaded = null
                expires = 0L
            }
            val points = pending ?: return
            if (now < retryAt) return
            val current = geometry
            try {
                // An inactive or persistently busy dynamic buffer may never grant a write.
                // Replace it with populated geometry after three retries, keeping the old
                // silhouette in its original pose until the replacement is ready.
                val target = if (current == null || current.capacity < points.size || failures >= 3) {
                    create(points).also {
                        geometry = it
                        current?.close()
                    }
                } else {
                    check(current.mesh.updateRawMeshVertexBuffer(0) { write(it, points, current.capacity) }) {
                        "dynamic vertex buffer busy"
                    }
                    current
                }
                checkNotNull(target.entity.components.get(TransformComponent::class.java)).apply {
                    setPosition(root.convertPositionFrom(points.first().vec(), null))
                    setQuaternion(root.convertRotationFrom(Quat.identity(), null))
                    setScaleVector(root.convertScaleFrom(Vector3(1f, 1f, 1f), null))
                }
                target.entity.enabled = true
                uploaded = points
                pending = null
                if (impact) expires = nowMs() + DURATION_MS
                if (target !== current || failures > 0 || impact) {
                    Log.i(TAG, "$name uploaded vertices=${points.size} capacity=${target.capacity} retries=$failures")
                }
                failures = 0
                retryAt = 0L
            } catch (failure: RuntimeException) {
                failures++
                if (failures == 1 || failures == 4) Log.w(TAG, "$name upload failed attempt=$failures", failure)
                retryAt = now + if (failures < 4) 12L else 250L
                if (failures >= 4 && impact) reset()
            }
        }

        fun reset() {
            geometry?.entity?.enabled = false
            pending = null
            uploaded = null
            expires = 0L
            retryAt = 0L
            failures = 0
        }

        fun close() {
            geometry?.close()
            geometry = null
            material.close()
        }
    }

    private val edges = Array(SLOTS) { Surface("Outline$it", false) }
    private val hits = Array(2) { Surface("Hit$it", true) }
    private var next = 0
    private var closed = false

    fun outline(slot: Int, points: List<V>?, focused: Boolean) {
        if (!closed) edges.getOrNull(slot)?.request(points, focused, nowMs())
    }

    fun show(points: List<V>, now: Long) {
        if (closed) return
        hits[next].request(points, false, now)
        next = (next + 1) % hits.size
    }

    fun update(now: Long) {
        if (closed) return
        edges.forEach { it.update(now) }
        hits.forEach { it.update(now) }
    }

    fun reset() {
        if (closed) return
        edges.forEach { it.reset() }
        hits.forEach { it.reset() }
    }

    fun close() {
        if (closed) return
        closed = true
        edges.forEach { it.close() }
        hits.forEach { it.close() }
    }
}
