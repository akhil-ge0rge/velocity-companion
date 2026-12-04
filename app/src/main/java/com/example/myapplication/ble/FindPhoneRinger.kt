package com.example.myapplication.ble

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/**
 * Rings and vibrates the phone when the watch asks for it ("find phone" on the watch). Uses the
 * alarm stream so it's heard even when the phone is on silent, and stops by itself after
 * [timeoutMillis] in case nobody is around to stop it.
 */
class FindPhoneRinger(context: Context, private val timeoutMillis: Long = 30_000) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var ringtone: Ringtone? = null
    private val autoStop = Runnable { stop() }
    var onStopped: (() -> Unit)? = null

    val isRinging get() = ringtone != null

    fun start() {
        if (ringtone != null) return
        val uri = RingtoneManager.getActualDefaultRingtoneUri(appContext, RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ringtone = RingtoneManager.getRingtone(appContext, uri)?.apply {
            audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
            play()
        }
        vibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0))
        main.removeCallbacks(autoStop)
        main.postDelayed(autoStop, timeoutMillis)
    }

    fun stop() {
        main.removeCallbacks(autoStop)
        val wasRinging = ringtone != null
        ringtone?.stop()
        ringtone = null
        vibrator()?.cancel()
        if (wasRinging) onStopped?.invoke()
    }

    private fun vibrator(): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            appContext.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            appContext.getSystemService(Vibrator::class.java)
        }
}
