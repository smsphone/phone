package app.phoneapps.calls.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Свой порядок контактов (перетаскиванием). Хранится только на телефоне: ключ — id контакта. */
class ContactOrder(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "order.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) = db.execSQL("CREATE TABLE corder(id INTEGER PRIMARY KEY, pos INTEGER NOT NULL)")
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {}

    suspend fun load(): Map<Long, Int> = withContext(Dispatchers.IO) {
        readableDatabase.rawQuery("SELECT id,pos FROM corder", null).use { c -> buildMap { while (c.moveToNext()) put(c.getLong(0), c.getInt(1)) } }
    }

    /** id контактов по порядку (для экспорта настроек). */
    suspend fun ids(): List<Long> = load().entries.sortedBy { it.value }.map { it.key }

    suspend fun save(ids: List<Long>) = withContext(Dispatchers.IO) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("corder", null, null)
            ids.forEachIndexed { i, id -> db.insert("corder", null, ContentValues().apply { put("id", id); put("pos", i) }) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
}
