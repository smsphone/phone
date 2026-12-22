package app.phoneapps.calls.record

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.InputStream

/** Готовая запись: файл и то, что известно из его имени. */
data class Recording(val file: File, val name: RecordName)

/** Файлы записей: личная папка приложения, другие приложения их не видят, пока владелец сам не поделится. */
object Recordings {
    private const val BIT_RATE = 48_000
    /** Короче — случайное касание, не храним. */
    private const val MIN_SECONDS = 1

    fun dir(ctx: Context): File = File(ctx.filesDir, "recordings").apply { mkdirs() }

    fun list(ctx: Context): List<Recording> = dir(ctx).listFiles().orEmpty()
        .mapNotNull { f -> RecordName.parse(f.name)?.let { Recording(f, it) } }
        .sortedByDescending { it.name.startedAt }

    /** Недописанные файлы после падения: без конца .m4a не открывается, восстановить нечего. */
    fun dropBroken(ctx: Context) = dir(ctx).listFiles().orEmpty().filter { it.name.endsWith(".part") }.forEach { it.delete() }

    /** Сжать PCM из [input] в .m4a, пока поток не кончится. Возвращает запись или null, если она слишком короткая. */
    fun write(ctx: Context, input: InputStream, startedAt: Long, incoming: Boolean, number: String, onPeak: (Int) -> Unit): Recording? {
        val part = File(dir(ctx), "$startedAt.part")
        try {
            val samples = encode(input, part, onPeak)
            val sec = (samples / RecordFormat.RATE).toInt()
            if (sec < MIN_SECONDS) return null
            val name = RecordName(startedAt, incoming, number, sec)
            val file = File(dir(ctx), name.fileName())
            check(part.renameTo(file)) { "не удалось сохранить файл" }
            return Recording(file, name)
        } finally { part.delete() }
    }

    private fun encode(input: InputStream, out: File, onPeak: (Int) -> Unit): Long {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RecordFormat.RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8 * 1024)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var muxer: MediaMuxer? = null
        var samples = 0L
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            muxer = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val info = MediaCodec.BufferInfo()
            val chunk = ByteArray(2048)
            val pcm = ShortArray(chunk.size / 2)
            var track = -1
            var ended = false
            while (true) {
                if (!ended) {
                    val i = codec.dequeueInputBuffer(10_000)
                    if (i >= 0) {
                        val n = readEven(input, chunk)
                        val us = samples * 1_000_000 / RecordFormat.RATE
                        if (n == 0) { codec.queueInputBuffer(i, 0, 0, us, MediaCodec.BUFFER_FLAG_END_OF_STREAM); ended = true }
                        else {
                            codec.getInputBuffer(i)!!.apply { clear(); put(chunk, 0, n) }
                            codec.queueInputBuffer(i, 0, n, us, 0)
                            samples += n / 2
                            for (k in 0 until n / 2) pcm[k] = ((chunk[k * 2].toInt() and 0xFF) or (chunk[k * 2 + 1].toInt() shl 8)).toShort()
                            onPeak(RecordFormat.peak(pcm, n / 2))
                        }
                    }
                }
                var o = codec.dequeueOutputBuffer(info, if (ended) 10_000 else 0)
                while (o != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = muxer.addTrack(codec.outputFormat); muxer.start() }
                    else if (o >= 0) {
                        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0 && track >= 0)
                            muxer.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                        codec.releaseOutputBuffer(o, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { if (track >= 0) muxer.stop(); return samples }
                    }
                    o = codec.dequeueOutputBuffer(info, 0)
                }
            }
        } finally {
            runCatching { codec.stop() }; codec.release()
            runCatching { muxer?.release() }
        }
    }

    /** Сколько есть, но целыми отсчётами (по 2 байта); 0 — поток кончился. */
    internal fun readEven(input: InputStream, buf: ByteArray): Int {
        var n = input.read(buf, 0, buf.size)
        if (n <= 0) return 0
        if (n % 2 != 0) { val b = input.read(); if (b < 0) n-- else buf[n++] = b.toByte() }
        return n
    }
}
