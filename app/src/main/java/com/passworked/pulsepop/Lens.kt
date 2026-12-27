package com.passworked.pulsepop

internal data class Lens(val fx: Float, val fy: Float, val cx: Float, val cy: Float) {
    fun valid() = fx in 30f..420f && fy in 30f..420f && cx in 0f..256f && cy in 0f..256f
    fun unproject(x: Float, y: Float, z: Float) = V((x-cx)*z/fx,(cy-y)*z/fy,-z)
}
