package com.audiobook.reader.playback

import kotlin.math.sqrt

/** Separates movement from gravity in accelerometer readings and sums it up between calls to [reset]. */
class MotionMeter {
    private val gravity = FloatArray(3)
    private var settled = false

    var readings = 0
        private set
    var max = 0f
        private set
    private var total = 0f
    val mean get() = if (readings == 0) 0f else total / readings
    val x get() = gravity[0]
    val y get() = gravity[1]
    val z get() = gravity[2]

    /** Returns the strength of the movement in m/s². */
    fun add(x: Float, y: Float, z: Float): Float {
        val reading = floatArrayOf(x, y, z)
        if (!settled) {
            reading.copyInto(gravity)
            settled = true
        }
        var sum = 0f
        for (i in 0..2) {
            val difference = reading[i] - gravity[i]
            sum += difference * difference
            gravity[i] += SMOOTHING * difference
        }
        val strength = sqrt(sum)
        readings++
        total += strength
        max = maxOf(max, strength)
        return strength
    }

    fun reset() {
        readings = 0
        total = 0f
        max = 0f
    }

    private companion object {
        /** Follows a change of position within about a second at 50 readings a second. */
        const val SMOOTHING = 0.02f
    }
}
