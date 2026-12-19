package app.phoneapps.calls.incall

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import android.util.Log
import app.phoneapps.calls.Graph
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Нарастающий звонок силами приложения: мелодию играет система, а мы на время звонка
 * опускаем громкость звонка до 1 и поднимаем её шагами до прежней. Прежняя громкость
 * записывается заранее и возвращается при ответе, отбое или следующем запуске приложения.
 */
object RingRamp {
    private const val PREFS = "ring_ramp"
    private const val KEY = "restore"
    private var job: Job? = null

    /** Системная настройка «Сначала вибрация, затем постепенно звонок» (есть не на всех телефонах). null — прочитать нельзя. */
    fun systemRampOn(ctx: Context): Boolean? = runCatching { Settings.System.getInt(ctx.contentResolver, "apply_ramping_ringer") == 1 }.getOrNull()

    fun start(ctx: Context, seconds: Int) {
        if (job != null) return
        val app = ctx.applicationContext
        val am = app.getSystemService(AudioManager::class.java)
        if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val target = am.getStreamVolume(AudioManager.STREAM_RING)
        if (target <= 1) return
        app.getSharedPreferences(PREFS, 0).edit().putInt(KEY, target).commit()
        runCatching { am.setStreamVolume(AudioManager.STREAM_RING, 1, 0) }.onFailure { Log.w("calls", "ramp: " + it); restore(app); return }
        val stepMs = (seconds.coerceIn(3, 60) * 1000L) / (target - 1)
        job = Graph.scope.launch {
            for (v in 2..target) {
                delay(stepMs)
                runCatching { am.setStreamVolume(AudioManager.STREAM_RING, v, 0) }
            }
        }
    }

    fun stop(ctx: Context) {
        job?.cancel(); job = null
        restore(ctx.applicationContext)
    }

    /** Вернуть громкость, если прошлый звонок оборвался посреди нарастания. */
    fun restore(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, 0)
        val v = p.getInt(KEY, -1)
        if (v < 0) return
        runCatching { ctx.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_RING, v, 0) }
        p.edit().remove(KEY).apply()
    }
}
