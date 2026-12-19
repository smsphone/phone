package app.phoneapps.calls.incall

import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.ContactsContract
import android.util.Log

/**
 * «Всегда со звуком»: если телефон на беззвучном, на вибрации, громкость звонка 0 или включено
 * «Не беспокоить», система этот входящий не прозвенит — тогда мелодию играет само приложение,
 * через поток будильника (его не глушат ни беззвучный режим, ни обычное «Не беспокоить»).
 * Громкость будильника на время звонка ставится выбранная и потом возвращается, даже если
 * приложение закрылось посреди звонка (запоминается заранее, как в RingRamp).
 * В режиме «Не беспокоить: полная тишина» Android глушит и будильники — тут ничего не сделать.
 */
object AlwaysRing {
    private const val PREFS = "always_ring"
    private const val KEY = "alarm_restore"
    private var player: MediaPlayer? = null
    private var vibrating: Vibrator? = null

    /** Система сама не прозвенит этот звонок. */
    fun needed(ctx: Context): Boolean {
        val am = ctx.getSystemService(AudioManager::class.java)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        return am.ringerMode != AudioManager.RINGER_MODE_NORMAL || am.getStreamVolume(AudioManager.STREAM_RING) == 0 ||
            nm.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
    }

    val playing: Boolean get() = player != null

    /** Своя мелодия контакта (если выбрана), иначе мелодия звонка телефона. */
    fun ringtoneFor(ctx: Context, contactId: Long?): Uri? {
        if (contactId != null && contactId > 0) runCatching {
            ctx.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.CUSTOM_RINGTONE),
                "${ContactsContract.Contacts._ID}=?", arrayOf(contactId.toString()), null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return Uri.parse(it) }
        return null
    }

    fun isStarred(ctx: Context, contactId: Long?): Boolean {
        if (contactId == null || contactId <= 0) return false
        return runCatching {
            ctx.contentResolver.query(ContactsContract.Contacts.CONTENT_URI, arrayOf(ContactsContract.Contacts.STARRED),
                "${ContactsContract.Contacts._ID}=?", arrayOf(contactId.toString()), null)?.use { c -> c.moveToFirst() && c.getInt(0) == 1 }
        }.getOrNull() == true
    }

    fun start(ctx: Context, ringtone: Uri?, volumePct: Int, vibrate: Boolean = true) {
        if (player != null) return
        val app = ctx.applicationContext
        val am = app.getSystemService(AudioManager::class.java)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val p = app.getSharedPreferences(PREFS, 0)
        if (!p.contains(KEY)) p.edit().putInt(KEY, am.getStreamVolume(AudioManager.STREAM_ALARM)).commit()
        runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, (max * volumePct.coerceIn(10, 100) / 100).coerceAtLeast(1), 0) }
        val uri = ringtone ?: RingtoneManager.getActualDefaultRingtoneUri(app, RingtoneManager.TYPE_RINGTONE)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
        player = runCatching {
            MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                setDataSource(app, uri)
                isLooping = true
                prepare(); start()
            }
        }.onFailure { Log.w("calls", "always ring: " + it) }.getOrNull()
        if (vibrate) runCatching {
            val v = app.getSystemService(Vibrator::class.java)
            @Suppress("DEPRECATION")
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 900, 700), 0),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
            vibrating = v
        }
        if (player == null && vibrating == null) restore(app)
    }

    fun stop(ctx: Context) {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        vibrating?.cancel(); vibrating = null
        restore(ctx.applicationContext)
    }

    /** Вернуть громкость будильника (в том числе после сбоя посреди звонка). */
    fun restore(ctx: Context) {
        val p = ctx.getSharedPreferences(PREFS, 0)
        val v = p.getInt(KEY, -1)
        if (v < 0) return
        runCatching { ctx.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_ALARM, v, 0) }
        p.edit().remove(KEY).apply()
    }
}
