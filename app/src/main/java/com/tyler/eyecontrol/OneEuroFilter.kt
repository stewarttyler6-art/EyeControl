package com.tyler.eyecontrol

import kotlin.math.PI
import kotlin.math.abs

class OneEuroFilter(
    private val minCutoff: Double = 1.0,
    private val beta: Double = 0.02,
    private val dCutoff: Double = 1.0
) {
    private var xPrev: Double? = null
    private var dxPrev: Double = 0.0
    private var tPrev: Long? = null

    private fun smoothingFactor(te: Double, cutoff: Double): Double {
        val r = 2.0 * PI * cutoff * te
        return r / (r + 1.0)
    }

    fun filter(value: Double, timestampNs: Long): Double {
        val prevT = tPrev
        val prevX = xPrev
        if (prevT == null || prevX == null) {
            tPrev = timestampNs
            xPrev = value
            return value
        }

        val te = ((timestampNs - prevT) / 1_000_000_000.0).coerceAtLeast(1e-4)
        val dx = (value - prevX) / te
        val aD = smoothingFactor(te, dCutoff)
        val dxHat = aD * dx + (1.0 - aD) * dxPrev

        val cutoff = minCutoff + beta * abs(dxHat)
        val a = smoothingFactor(te, cutoff)
        val xHat = a * value + (1.0 - a) * prevX

        tPrev = timestampNs
        xPrev = xHat
        dxPrev = dxHat
        return xHat
    }

    fun reset() {
        xPrev = null
        dxPrev = 0.0
        tPrev = null
    }
}
