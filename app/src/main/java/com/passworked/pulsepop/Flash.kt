package com.passworked.pulsepop

import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.ModelEntity
import com.pico.spatial.core.ecs.TransformComponent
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

/** Main-thread only. The masks live independently of target HP, including on the killing shot. */
internal class Flash(private val root: Entity) {
    private companion object {
        const val VERTICES = 3072 * 3
        const val DURATION_MS = 135L
    }

    private val white = UnlitMaterial.create().apply {
        setBaseColor(Color4(1f, 1f, 1f, 1f))
        setCullingMode(MaterialCullingMode.NONE)
    }

    // Two independent slots keep simultaneous left/right hits visible. Reuse the index buffers
    // and collapse unused triangles to a point, so an earlier, larger outline cannot leak through.
    private inner class Mask(index: Int) {
        private val xyz = FloatArray(VERTICES * 3)
        private val mesh = createMesh(index)
        private val entity = ModelEntity(mesh, white).also {
            it.enabled = false
            root.addChild(it)
        }
        private var expires = 0L
        private var pending = false
        private var lastWrite = Long.MIN_VALUE

        private fun write(buffer: ByteBuffer): Boolean {
            // The only stream is packed FLOAT3 starting at byte zero.
            buffer.position(0)
            buffer.asFloatBuffer().put(xyz)
            return true
        }

        private fun createMesh(index: Int): MeshResource {
            val descriptor = RawMeshDescriptorBuilder().use { b ->
                b.streamLayout(RawMeshStreamLayout(bufferSlot = 0, stride = 12))
                    .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3))
                    .vertexCount(VERTICES).indexCount(VERTICES)
                    .indexType(MeshIndexSizeType.UNSIGNED_SHORT).isDynamic(true)
                    .boundingBox(BoundingBox(Vector3.ZERO, Vector3(1f, 1f, 1f)))
                    .addSubMesh(0, VERTICES, 0, "mask", PrimitiveType.TRIANGLES)
                    .build()
            }
            return descriptor.use { desc ->
                RawMesh.create(desc).use { raw ->
                    check(raw.populateVertexBuffer(0, ::write))
                    check(raw.populateIndicesBuffer { buffer ->
                        repeat(VERTICES) { i -> buffer.putShort(i * 2, i.toShort()) }
                        true
                    })
                    MeshResource.createWithRawMesh(raw, "PulsePopFlash$index")
                }
            }
        }

        fun show(points: List<V>, now: Long) {
            // Stage-space offsets share one transform. This avoids one ECS call per vertex.
            val pivot = points.first()
            var n = 0
            for (point in points) {
                xyz[n++] = point.x - pivot.x
                xyz[n++] = point.y - pivot.y
                xyz[n++] = point.z - pivot.z
            }
            xyz.fill(0f, n)
            entity.enabled = false
            checkNotNull(entity.components.get(TransformComponent::class.java)).apply {
                setPosition(root.convertPositionFrom(pivot.vec(), null))
                setQuaternion(root.convertRotationFrom(Quat.identity(), null))
                setScaleVector(root.convertScaleFrom(Vector3(1f, 1f, 1f), null))
            }
            expires = now + DURATION_MS
            pending = true
            update(now)
        }

        fun update(now: Long) {
            if (expires == 0L) return
            if (now >= expires) {
                reset()
            } else if (pending && lastWrite != now) {
                // A temporarily busy GPU slot can be retried on the next frame.
                lastWrite = now
                if (mesh.updateRawMeshVertexBuffer(0, ::write)) {
                    pending = false
                    entity.enabled = true
                    android.util.Log.i(TAG, "flash visible durationMs=${expires-now}")
                }
            }
        }

        fun reset() {
            if (expires == 0L) return
            expires = 0L
            pending = false
            entity.enabled = false
            xyz.fill(0f)
        }

        fun close() {
            entity.destroy()
            mesh.close()
        }
    }

    private val masks = arrayOf(Mask(0), Mask(1))
    private var next = 0
    private var closed = false

    fun show(points: List<V>, now: Long) {
        if (closed || points.size !in 3..VERTICES || points.size % 3 != 0 || !points.all { it.finite() }) return
        masks[next].show(points, now)
        next = (next + 1) % masks.size
    }

    fun update(now: Long) {
        if (!closed) masks.forEach { it.update(now) }
    }

    fun reset() {
        if (!closed) masks.forEach { it.reset() }
    }

    fun close() {
        if (closed) return
        closed = true
        masks.forEach { it.close() }
        white.close()
    }
}
