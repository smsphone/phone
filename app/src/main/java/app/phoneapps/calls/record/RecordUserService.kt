package app.phoneapps.calls.record

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import androidx.annotation.RequiresApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Захват разговора. Обычному приложению источник VOICE_CALL закрыт: нужно разрешение CAPTURE_AUDIO_OUTPUT, его дают
 * только системе. У оболочки отладки (com.android.shell, uid 2000) оно есть, а Shizuku запускает эту службу от её имени.
 * Кодирование и файлы — в приложении: в его папку процесс shell писать не может, поэтому звук идёт через канал (pipe).
 *
 * Способ (контекст com.android.shell для AudioRecord) — из scrcpy (Apache-2.0); перебор источников при тишине —
 * мысль из cally (GPL-3.0). См. NOTICE.md.
 *
 * Конструктор без параметров обязателен: Shizuku создаёт класс по имени (см. proguard-rules.pro).
 */
@RequiresApi(Build.VERSION_CODES.S)
class RecordUserService : IRecordService.Stub() {
    @Volatile private var pump: Pump? = null

    override fun destroy() { stop(); exitProcess(0) }

    @Synchronized
    override fun start(): ParcelFileDescriptor {
        stop()
        // Первый источник открываем сразу: если не открылся ни один, приложение узнает причину.
        val first = open(0)
        val pipe = try { ParcelFileDescriptor.createPipe() } catch (e: Throwable) { first.close(); throw IllegalStateException("канал: " + e.message) }
        pump = Pump(first, pipe[1]).also { it.start() }
        return pipe[0]
    }

    @Synchronized
    override fun stop() {
        val p = pump ?: return
        pump = null
        p.running = false
        runCatching { p.join(2_000) }
    }

    override fun source(): Int = pump?.capture?.kind ?: RecordFormat.SRC_NONE

    /** Один или два AudioRecord, которые читаются как один поток. */
    private class Capture(val index: Int, val kind: Int, private val records: List<AudioRecord>) {
        private val second = ShortArray(CHUNK)

        /** Меньше нуля — источник умер. */
        fun read(buf: ShortArray): Int {
            val n = records[0].read(buf, 0, CHUNK, AudioRecord.READ_BLOCKING)
            if (n <= 0 || records.size == 1) return n
            val m = records[1].read(second, 0, n, AudioRecord.READ_BLOCKING)
            if (m < 0) return m
            RecordFormat.mix(buf, second, m)
            return n
        }

        fun close() = records.forEach { r -> runCatching { r.stop() }; runCatching { r.release() } }
    }

    private inner class Pump(first: Capture, private val out: ParcelFileDescriptor) : Thread("call-record") {
        @Volatile var running = true
        @Volatile var capture: Capture = first

        override fun run() {
            val pcm = ShortArray(CHUNK)
            val bytes = ByteArray(CHUNK * 2)
            var heard = false
            var silent = 0L // отсчётов тишины подряд у нынешнего источника
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(out).use { o ->
                    while (running) {
                        val n = capture.read(pcm)
                        if (n < 0) { Log.w(TAG, "read: $n"); if (!next()) break; silent = 0; continue }
                        if (!heard) {
                            if (RecordFormat.peak(pcm, n) > RecordFormat.SILENCE_PEAK) heard = true
                            else {
                                // Источник открылся, но отдаёт нули: так бывает у части производителей. Пробуем следующий.
                                silent += n
                                val limit = if (capture.kind == RecordFormat.SRC_CALL) SILENT_FIRST_S else SILENT_NEXT_S
                                if (silent > limit * RecordFormat.RATE) { silent = 0; if (capture.index < SOURCES.lastIndex) next() }
                            }
                        }
                        for (i in 0 until n) { val v = pcm[i].toInt(); bytes[i * 2] = v.toByte(); bytes[i * 2 + 1] = (v shr 8).toByte() }
                        o.write(bytes, 0, n * 2)
                    }
                }
            } catch (e: Throwable) {
                Log.i(TAG, "pump: $e") // приложение закрыло канал
            } finally { capture.close() }
        }

        /** Следующий источник; false — больше нет (нынешний остаётся). */
        private fun next(): Boolean = try {
            val c = open(capture.index + 1)
            capture.close(); capture = c
            Log.i(TAG, "source -> ${c.kind}")
            true
        } catch (e: Throwable) { Log.w(TAG, "next: $e"); false }
    }

    /** Открыть первый рабочий источник, начиная с [from]. */
    private fun open(from: Int): Capture {
        val errors = ArrayList<String>()
        for (i in from..SOURCES.lastIndex) {
            val (kind, ids) = SOURCES[i]
            val opened = ArrayList<AudioRecord>()
            try {
                for (id in ids) opened += onMain { record(id) }
                for (r in opened) {
                    r.startRecording()
                    check(r.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "не запустился" }
                }
                return Capture(i, kind, opened)
            } catch (e: Throwable) {
                opened.forEach { r -> runCatching { r.release() } }
                Log.w(TAG, "source $kind: $e")
                errors += "$kind: " + (e.message ?: e.javaClass.simpleName)
            }
        }
        // Через Binder без потерь проходит только небольшой набор исключений; IllegalStateException — из них.
        throw IllegalStateException("источник звука не открылся (" + errors.joinToString("; ") + ")")
    }

    @SuppressLint("MissingPermission") // RECORD_AUDIO и CAPTURE_AUDIO_OUTPUT есть у com.android.shell
    private fun record(source: Int): AudioRecord {
        val min = AudioRecord.getMinBufferSize(RecordFormat.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord.Builder()
            .setContext(ShellContext(systemContext()))
            .setAudioSource(source)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RecordFormat.RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build())
            .setBufferSizeInBytes(maxOf(min * 4, RecordFormat.RATE)) // не меньше половины секунды
            .build()
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); error("не инициализирован") }
        return r
    }

    /** AudioRecord создаём в главном потоке службы: в потоке Binder нет Looper, а личность вызова — чужая. */
    private fun <T> onMain(block: () -> T): T {
        val main = Looper.getMainLooper()
        if (main.thread === Thread.currentThread()) return block()
        var result: Result<T>? = null
        val done = CountDownLatch(1)
        Handler(main).post { result = runCatching(block); done.countDown() }
        check(done.await(5, TimeUnit.SECONDS)) { "служба не ответила" }
        return result!!.getOrThrow()
    }

    @SuppressLint("PrivateApi", "DiscouragedPrivateApi")
    private fun systemContext(): Context {
        // ActivityThread в процессе службы уже создан самим Shizuku.
        val cls = Class.forName("android.app.ActivityThread")
        val at = cls.getMethod("currentActivityThread").invoke(null) ?: error("нет ActivityThread")
        return cls.getMethod("getSystemContext").invoke(at) as Context
    }

    /** Представляется пакетом com.android.shell: пару «uid 2000 + пакет приложения» система отклоняет. */
    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName(): String = SHELL
        override fun getOpPackageName(): String = SHELL
        override fun getApplicationContext(): Context = this
        override fun getAttributionSource(): AttributionSource =
            AttributionSource.Builder(Process.SHELL_UID).setPackageName(SHELL).build()
        override fun getDeviceId(): Int = 0 // Context.DEVICE_ID_DEFAULT
    }

    private companion object {
        const val TAG = "RecordUserService"
        const val SHELL = "com.android.shell"
        const val CHUNK = RecordFormat.RATE / 50 * 2 // 40 мс
        const val SILENT_FIRST_S = 6L
        /** До микрофона дольше: с ним собеседника почти не слышно, а тишина может быть и настоящей (оба молчат). */
        const val SILENT_NEXT_S = 15L
        val SOURCES = listOf(
            RecordFormat.SRC_CALL to listOf(MediaRecorder.AudioSource.VOICE_CALL),
            RecordFormat.SRC_UP_DOWN to listOf(MediaRecorder.AudioSource.VOICE_UPLINK, MediaRecorder.AudioSource.VOICE_DOWNLINK),
            RecordFormat.SRC_MIC to listOf(MediaRecorder.AudioSource.MIC),
        )
    }
}
