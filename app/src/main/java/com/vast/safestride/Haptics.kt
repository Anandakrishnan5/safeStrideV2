package com.vast.safestride

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator

class Haptics(context: Context) {
    private val vibrator = context.getSystemService(Vibrator::class.java)

    /** Three short pulses = obstacle ahead. */
    fun warn() {
        if (vibrator?.hasVibrator() != true) return
        vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 120, 80, 120, 80, 120), -1))
    }

    /**
     * Something SUDDENLY appeared in front of the camera. Deliberately different from warn(): two long, full-strength
     * buzzes, or one very long buzz when it is closer than ~1.2 m, so it cannot be mistaken for a routine alert.
     */
    fun sudden(distanceM: Float?) {
        val v = vibrator ?: return
        if (!v.hasVibrator()) return
        val close = distanceM != null && distanceM < 1.2f
        val timings = if (close) longArrayOf(0, 600) else longArrayOf(0, 280, 70, 280)
        if (v.hasAmplitudeControl()) {
            val amps = if (close) intArrayOf(0, 255) else intArrayOf(0, 255, 0, 255)
            v.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
        } else v.vibrate(VibrationEffect.createWaveform(timings, -1))
    }

    /** One short pulse = I heard you / ready. */
    fun tick() {
        if (vibrator?.hasVibrator() != true) return
        vibrator.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
    }
}
