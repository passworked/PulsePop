package com.passworked.pulsepop

import kotlin.math.abs

/** Spatial service extrinsic, metres, camera -> head. Row-major, column vectors. */
internal class Optics(private val a: FloatArray) {
    init { require(a.size == 16 && a.all(Float::isFinite)) }
    private fun row(i: Int) = V(a[i],a[i+1],a[i+2])
    private val x = row(0)
    private val y = row(4)
    private val z = row(8)
    private val origin = V(a[3],a[7],a[11])
    init {
        require((12..14).all { abs(a[it]) < .0001f } && abs(a[15]-1f) < .0001f)
        require(origin.length() < .3f && listOf(x,y,z).all { abs(it.length()-1f) < .002f })
        require(abs(x.dot(y)) < .002f && (x.cross(y)-z).length() < .004f)
    }
    fun toHead(p: V) = V(x.dot(p),y.dot(p),z.dot(p)) + origin
    fun directionFromHead(d: V) = x*d.x + y*d.y + z*d.z
}
