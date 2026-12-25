package app.phoneapps.calls.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class HiddenNumber(val key: String, val label: String, val added: Long)
data class SilencedCall(val id: Long, val number: String, val time: Long, val reason: String, val label: String)

/**
 * Решения пользователя и журнал тихих звонков. Хранится только на телефоне
 * (резервная копия Android для приложения выключена).
 */
class LocalStore(ctx: Context) : SQLiteOpenHelper(ctx, "calls.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE hidden(k TEXT PRIMARY KEY, label TEXT NOT NULL, added INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE silenced(id INTEGER PRIMARY KEY AUTOINCREMENT, number TEXT NOT NULL, time INTEGER NOT NULL, reason TEXT NOT NULL, label TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

    fun hiddenKeys(): Set<String> = readableDatabase.rawQuery("SELECT k FROM hidden", null).use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }
    fun hidden(): List<HiddenNumber> = readableDatabase.rawQuery("SELECT k,label,added FROM hidden ORDER BY added DESC", null).use { c ->
        buildList { while (c.moveToNext()) add(HiddenNumber(c.getString(0), c.getString(1), c.getLong(2))) }
    }
    fun hide(key: String, label: String) {
        writableDatabase.insertWithOnConflict("hidden", null, ContentValues().apply {
            put("k", key); put("label", label); put("added", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun unhide(key: String) { writableDatabase.delete("hidden", "k=?", arrayOf(key)) }

    /** Импорт настроек: заменить список «без звука» целиком, одной транзакцией. */
    fun replaceHidden(list: List<HiddenNumber>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("hidden", null, null)
            for (h in list) db.insertWithOnConflict("hidden", null, ContentValues().apply {
                put("k", h.key); put("label", h.label); put("added", h.added)
            }, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun logSilenced(number: String, reason: String, label: String) {
        writableDatabase.insert("silenced", null, ContentValues().apply {
            put("number", number); put("time", System.currentTimeMillis()); put("reason", reason); put("label", label)
        })
        writableDatabase.delete("silenced", "time < ?", arrayOf((System.currentTimeMillis() - 90L * 24 * 3600 * 1000).toString()))
    }
    fun silenced(): List<SilencedCall> = readableDatabase.rawQuery("SELECT id,number,time,reason,label FROM silenced ORDER BY time DESC LIMIT 500", null).use { c ->
        buildList { while (c.moveToNext()) add(SilencedCall(c.getLong(0), c.getString(1), c.getLong(2), c.getString(3), c.getString(4))) }
    }
    /** Был ли этот номер заглушён недавно: так приёмник пропущенных узнаёт тихий звонок на Android ниже 15. */
    fun silencedRecently(key: String, withinMs: Long = 10 * 60_000L): Boolean =
        silenced().any { it.time > System.currentTimeMillis() - withinMs && app.phoneapps.calls.smart.Numbers.key(it.number) == key }
    /**
     * Был ли заглушён именно этот звонок: запись о тишине для номера в пределах windowMs от начала звонка в журнале.
     * Повторный звонок того же номера через несколько минут сюда не попадает и получает обычное уведомление.
     */
    fun silencedAt(key: String, callTime: Long, windowMs: Long = 60_000L): Boolean =
        silenced().any { kotlin.math.abs(it.time - callTime) <= windowMs && app.phoneapps.calls.smart.Numbers.key(it.number) == key }
    fun deleteSilenced(id: Long) { writableDatabase.delete("silenced", "id=?", arrayOf(id.toString())) }
    fun clearSilenced() { writableDatabase.delete("silenced", null, null) }
}
