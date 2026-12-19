package app.phoneapps.calls.tg

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Всё модуля Telegram лежит в noBackupFilesDir/tg: не попадает ни в резервную копию, ни при переносе на новый телефон. */
internal object TgFiles {
    fun dir(ctx: Context): File = File(ctx.noBackupFilesDir, "tg").apply { mkdirs() }
    fun tdlib(ctx: Context): File = File(dir(ctx), "td")

    fun writeAtomic(f: File, bytes: ByteArray) {
        val af = AtomicFile(f)
        val out = af.startWrite()
        try { out.write(bytes); af.finishWrite(out) } catch (t: Throwable) { af.failWrite(out); throw t }
    }
}

/** Несекретные флаги (включено, выполнен ли вход, своё имя для экрана). Обычный JSON: читается за миллисекунды. */
internal class TgConfig(ctx: Context) {
    private val f = File(TgFiles.dir(ctx), "state.json")
    @Volatile var enabled = true; private set
    @Volatile var loggedIn = false; private set
    @Volatile var me: String? = null; private set

    init {
        runCatching {
            if (f.exists()) {
                val o = JSONObject(AtomicFile(f).readFully().toString(Charsets.UTF_8))
                enabled = o.optBoolean("enabled", true)
                loggedIn = o.optBoolean("loggedIn", false)
                me = o.optString("me").ifEmpty { null }
            }
        }
    }

    @Synchronized fun update(enabled: Boolean = this.enabled, loggedIn: Boolean = this.loggedIn, me: String? = this.me) {
        this.enabled = enabled; this.loggedIn = loggedIn; this.me = me
        val o = JSONObject().put("enabled", enabled).put("loggedIn", loggedIn)
        if (me != null) o.put("me", me)
        runCatching { TgFiles.writeAtomic(f, o.toString().toByteArray()) }
    }

    @Synchronized fun wipe() { enabled = true; loggedIn = false; me = null; f.delete() }
}

/**
 * api_id, api_hash (их вводит сам пользователь, зарегистрировав приложение на my.telegram.org) и ключ шифрования базы TDLib.
 * Хранятся зашифрованными AES-256-GCM ключом из Android Keystore (ключ не покидает устройство).
 */
internal object TgSecrets {
    class Data(val apiId: Int, val apiHash: String, val dbKey: ByteArray)

    private const val ALIAS = "app.phoneapps.calls.tg.secrets"
    private fun file(ctx: Context) = File(TgFiles.dir(ctx), "secrets.bin")

    fun exists(ctx: Context) = file(ctx).exists()

    fun save(ctx: Context, apiId: Int, apiHash: String) {
        val dbKey = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val json = JSONObject().put("apiId", apiId).put("apiHash", apiHash)
            .put("dbKey", Base64.encodeToString(dbKey, Base64.NO_WRAP)).toString().toByteArray()
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val iv = c.iv
        val ct = c.doFinal(json)
        TgFiles.writeAtomic(file(ctx), byteArrayOf(iv.size.toByte()) + iv + ct)
    }

    fun load(ctx: Context): Data? = runCatching {
        val f = file(ctx)
        if (!f.exists()) return null
        val all = AtomicFile(f).readFully()
        val n = all[0].toInt()
        val iv = all.copyOfRange(1, 1 + n)
        val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)) }
        val o = JSONObject(c.doFinal(all, 1 + n, all.size - 1 - n).toString(Charsets.UTF_8))
        Data(o.getInt("apiId"), o.getString("apiHash"), Base64.decode(o.getString("dbKey"), Base64.NO_WRAP))
    }.getOrNull()

    fun wipe(ctx: Context) {
        file(ctx).delete()
        runCatching { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) }
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        g.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return g.generateKey()
    }
}

/**
 * Кеш ответов и журнал сетевых запросов (SQLite в noBackupFilesDir/tg/names.db).
 * lookups: номер (цифры E.164), статус, имя, username, когда проверяли. netlog: только время запросов (для лимита), без номеров.
 */
internal class TgStore(ctx: Context) : SQLiteOpenHelper(ctx, File(TgFiles.dir(ctx), "names.db").path, null, 1) {
    init { setWriteAheadLoggingEnabled(true) }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE lookups(digits TEXT PRIMARY KEY, status TEXT NOT NULL, name TEXT, username TEXT, checked_at INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX lookups_ts ON lookups(checked_at)")
        db.execSQL("CREATE TABLE netlog(ts INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY, v INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun get(d: String): TgResult? =
        readableDatabase.rawQuery("SELECT status,name,username,checked_at FROM lookups WHERE digits=?", arrayOf(d)).use { c ->
            if (c.moveToFirst()) TgResult(c.getString(0), c.getString(1), c.getString(2), c.getLong(3)) else null
        }

    fun put(d: String, r: TgResult) {
        writableDatabase.execSQL(
            "INSERT OR REPLACE INTO lookups(digits,status,name,username,checked_at) VALUES(?,?,?,?,?)",
            arrayOf<Any?>(d, r.status, r.name, r.username, r.checkedAt)
        )
    }

    fun recent(limit: Int): List<Pair<String, TgResult>> =
        readableDatabase.rawQuery("SELECT digits,status,name,username,checked_at FROM lookups ORDER BY checked_at DESC LIMIT $limit", null).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0) to TgResult(c.getString(1), c.getString(2), c.getString(3), c.getLong(4))) }
        }

    /** История — не дольше 30 дней и не больше 500 строк. */
    fun trim(now: Long) {
        val db = writableDatabase
        db.execSQL("DELETE FROM lookups WHERE checked_at < ? OR checked_at > ?", arrayOf<Any>(now - 30 * TgCachePolicy.DAY, now + TgCachePolicy.DAY))
        db.execSQL("DELETE FROM lookups WHERE digits NOT IN (SELECT digits FROM lookups ORDER BY checked_at DESC LIMIT 500)")
        db.execSQL("DELETE FROM netlog WHERE ts < ? OR ts > ?", arrayOf<Any>(now - TgCachePolicy.HOUR, now + TgCachePolicy.HOUR))
    }

    fun clearLookups() { writableDatabase.execSQL("DELETE FROM lookups") }

    fun stamps(): List<Long> = readableDatabase.rawQuery("SELECT ts FROM netlog", null).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }
    fun addStamp(ts: Long) { writableDatabase.execSQL("INSERT INTO netlog(ts) VALUES(?)", arrayOf<Any>(ts)) }

    fun getLong(k: String): Long = readableDatabase.rawQuery("SELECT v FROM kv WHERE k=?", arrayOf(k)).use { c -> if (c.moveToFirst()) c.getLong(0) else 0L }
    fun putLong(k: String, v: Long) { writableDatabase.execSQL("INSERT OR REPLACE INTO kv(k,v) VALUES(?,?)", arrayOf<Any>(k, v)) }

    fun wipeAll() {
        val db = writableDatabase
        db.execSQL("DELETE FROM lookups"); db.execSQL("DELETE FROM netlog"); db.execSQL("DELETE FROM kv")
    }
}
