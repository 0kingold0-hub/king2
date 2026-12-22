package com.example.service

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

enum class AlertKind {
    NEW_SIGNAL,
    TP_HIT,
    SL_HIT
}

/**
 * Plays lightweight sound + vibration alerts on new signal, TP hit, and SL hit without bundled audio files.
 */
object AlertNotifier {

    fun trigger(context: Context, kind: AlertKind) {
        vibrate(context, kind)
        playTone(kind)
    }

    private fun vibrate(context: Context, kind: AlertKind) {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return

            if (!vibrator.hasVibrator()) return
            val pattern = when (kind) {
                AlertKind.NEW_SIGNAL -> longArrayOf(0, 120, 80, 120)
                AlertKind.TP_HIT -> longArrayOf(0, 90, 60, 180)
                AlertKind.SL_HIT -> longArrayOf(0, 350)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        } catch (_: Exception) {
            // Safe ignore if vibration unavailable
        }
    }

    private fun playTone(kind: AlertKind) {
        try {
            val tone = when (kind) {
                AlertKind.NEW_SIGNAL -> ToneGenerator.TONE_PROP_BEEP2
                AlertKind.TP_HIT -> ToneGenerator.TONE_PROP_ACK
                AlertKind.SL_HIT -> ToneGenerator.TONE_PROP_NACK
            }
            val durationMs = when (kind) {
                AlertKind.NEW_SIGNAL -> 220
                AlertKind.TP_HIT -> 280
                AlertKind.SL_HIT -> 360
            }
            val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
            tg.startTone(tone, durationMs)
            Thread {
                try {
                    Thread.sleep((durationMs + 100).toLong())
                } catch (_: InterruptedException) { }
                try { tg.release() } catch (_: Exception) { }
            }.start()
        } catch (_: Exception) {
            // Safe ignore if audio stream blocked
        }
    }
}
