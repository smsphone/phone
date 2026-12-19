package app.phoneapps.calls.smart

import android.content.Context
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Кому диапазон номеров выдан по реестру Российской системы и плана нумерации (Минцифры).
 * Номер мог быть перенесён к другому оператору (MNP), поэтому в интерфейсе: «выдан оператору …», а не «оператор».
 * [mobile] — диапазон из DEF-кодов 9xx; false — географические ABC (3xx, 4xx, 8xx, включая 800).
 */
data class NumInfo(val operator: String, val region: String, val mobile: Boolean)

/**
 * Офлайн-справочник плана нумерации: assets/numplan.bin (gzip), без сети.
 * Загружается лениво при первом [lookup]; вызывать не на главном потоке (это забота вызывающего).
 */
object NumPlan {
    const val ASSET = "numplan.bin"

    @Volatile private var appContext: Context? = null
    @Volatile private var table: Table? = null
    @Volatile private var failed = false

    fun init(ctx: Context) {
        appContext = ctx.applicationContext
    }

    /** Дата выгрузки реестра, из которой собран файл; null, пока данные не загружены. */
    val dataDate: String? get() = table?.date

    /** Откуда данные (строка из файла). */
    val source: String? get() = table?.source

    /** Число диапазонов в загруженной таблице (0, пока не загружена). */
    val size: Int get() = table?.start?.size ?: 0

    /** +7XXXXXXXXXX, 8XXXXXXXXXX, 7XXXXXXXXXX или 10 цифр; короткие, иностранные и неизвестные диапазоны — null. */
    fun lookup(raw: String): NumInfo? {
        val n = national(raw) ?: return null
        val t = table ?: load() ?: return null
        return t.find(n)
    }

    /** Национальный 10-значный номер (без 7/8) или null. Пробелы, скобки, дефисы и точки допускаются. */
    fun national(raw: String): Long? {
        val t = raw.trim()
        if (t.isEmpty() || t.any { !(it.isDigit() || it == '+' || it == ' ' || it == '-' || it == '(' || it == ')' || it == '.' || it == '\u00A0') }) return null
        if (t.lastIndexOf('+') > 0) return null
        val d = t.filter { it in '0'..'9' }
        val ten = when {
            t.startsWith("+") -> if (d.length == 11 && d[0] == '7') d.substring(1) else null
            d.length == 11 && (d[0] == '7' || d[0] == '8') -> d.substring(1)
            d.length == 10 -> d
            else -> null
        } ?: return null
        return ten.toLong()
    }

    /** Загрузить таблицу из потока (тот же формат, что в assets). Для тестов и для обновлённого файла. */
    fun load(input: InputStream) {
        table = read(input)
        failed = false
    }

    @Synchronized
    private fun load(): Table? {
        table?.let { return it }
        if (failed) return null
        val ctx = appContext ?: return null
        return try {
            ctx.assets.open(ASSET).use { read(it) }.also { table = it }
        } catch (e: Exception) {
            failed = true
            null
        }
    }

    private class Table(
        val date: String,
        val source: String,
        val ops: Array<String>,
        val regions: Array<String>,
        val start: LongArray,
        val end: LongArray,
        val op: IntArray,
        val region: IntArray,
        val mobile: BooleanArray,
    ) {
        fun find(n: Long): NumInfo? {
            var lo = 0
            var hi = start.size - 1
            var at = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (start[mid] <= n) { at = mid; lo = mid + 1 } else hi = mid - 1
            }
            if (at < 0 || n > end[at]) return null
            return NumInfo(ops[op[at]], regions[region[at]], mobile[at])
        }
    }

    /**
     * Формат (после gzip): "NUMPLAN1"; строки — u16 длина + UTF-8 (как DataOutput.writeUTF для BMP):
     * дата, источник; i32 N + N строк операторов; i32 M + M строк регионов; i32 R;
     * затем столбцы по R значений varint: зазор до начала (start - prevEnd - 1, prevEnd = -1 вначале),
     * длина - 1, индекс оператора, индекс региона; затем R байт флагов (бит 0 — мобильный DEF).
     */
    private fun read(input: InputStream): Table {
        val b = GZIPInputStream(input.buffered(1 shl 16), 1 shl 16).use { it.readBytes() }
        var p = 0
        fun u8(): Int = b[p++].toInt() and 0xFF
        fun i32(): Int = (u8() shl 24) or (u8() shl 16) or (u8() shl 8) or u8()
        fun str(): String {
            val len = (u8() shl 8) or u8()
            val s = String(b, p, len, Charsets.UTF_8)
            p += len
            return s
        }
        fun varint(): Long {
            var shift = 0
            var v = 0L
            while (true) {
                val x = u8()
                v = v or ((x and 0x7F).toLong() shl shift)
                if (x and 0x80 == 0) return v
                shift += 7
                require(shift < 64) { "bad varint" }
            }
        }
        require(String(b, 0, 8, Charsets.US_ASCII) == "NUMPLAN1") { "not a numplan file" }
        p = 8
        val date = str()
        val source = str()
        val ops = Array(i32()) { str() }
        val regions = Array(i32()) { str() }
        val r = i32()
        val start = LongArray(r)
        val end = LongArray(r)
        var prev = -1L
        for (i in 0 until r) start[i] = varint() // зазоры, ниже превращаются в начала
        val op = IntArray(r)
        val region = IntArray(r)
        for (i in 0 until r) {
            val s = prev + 1 + start[i]
            val e = s + varint()
            start[i] = s
            end[i] = e
            prev = e
        }
        for (i in 0 until r) op[i] = varint().toInt()
        for (i in 0 until r) region[i] = varint().toInt()
        val mobile = BooleanArray(r) { (u8() and 1) != 0 }
        require(p == b.size) { "trailing bytes" }
        for (i in 0 until r) require(op[i] < ops.size && region[i] < regions.size) { "bad index at $i" }
        return Table(date, source, ops, regions, start, end, op, region, mobile)
    }
}
